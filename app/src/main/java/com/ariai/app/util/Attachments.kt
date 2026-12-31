package com.ariai.app.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Base64
import com.googlecode.tesseract.android.TessBaseAPI
import com.ariai.app.data.models.Attachment
import com.ariai.app.data.models.AttachmentType
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val MAX_IMAGE_EDGE = 1024
private const val MAX_PDF_BYTES = 20L * 1024 * 1024
// Pages are read in order until the character budget is used; this cap only bounds the work on huge files.
internal const val MAX_PDF_EXTRACT_PAGES = 200
internal fun pdfPageCountToExtract(pageCount: Int, maximumPages: Int = MAX_PDF_EXTRACT_PAGES): Int =
    pageCount.coerceAtLeast(0).coerceAtMost(maximumPages.coerceAtLeast(0))
private const val MAX_OCR_PAGES = 20
private const val MAX_OCR_PAGE_EDGE = 1800
private const val OCR_UNAVAILABLE_NOTICE = "\n[Offline OCR could not process some scanned pages.]"
private val OCR_MODEL_SIZES = mapOf("eng.traineddata" to 4_113_088L, "fas.traineddata" to 431_500L)
private val OCR_DATA_LOCK = Any()

sealed interface ReadResult {
    data class Ok(val attachment: Attachment) : ReadResult
    data class Error(val message: String) : ReadResult
}

/**
 * Reads a file picked by the user. Images are scaled down and WebP-encoded to keep
 * requests small; text-like files are returned as text to inline into the prompt.
 */
suspend fun readAttachment(context: Context, uri: Uri, extractedDocumentText: String? = null): ReadResult =
    withContext(Dispatchers.IO) {
        readAttachmentOnIo(AttachmentReadRequest(context, uri, extractedDocumentText))
    }

internal fun extractPdfText(context: Context, uri: Uri): String {
    val temp = File.createTempFile("ariai-pdf-", ".pdf", context.cacheDir)
    try {
        val input = context.contentResolver.openInputStream(uri) ?: throw AttachmentReadException("Could not open PDF.")
        input.use { source ->
            temp.outputStream().buffered().use { target ->
                copyBounded(source, target, MAX_PDF_BYTES, "PDF is larger than 20 MB.")
            }
        }
        return extractPdfTextFromFile(context, temp)
    } finally {
        temp.delete()
    }
}

internal fun extractPdfTextFromFile(context: Context, pdfFile: File): String {
    com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(context.applicationContext)
    val document = try {
        com.tom_roush.pdfbox.pdmodel.PDDocument.load(pdfFile)
    } catch (password: com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException) {
        throw AttachmentReadException("This PDF is password-protected.")
    }
    document.use { pdf ->
        if (pdf.numberOfPages <= 0) throw AttachmentReadException("This PDF has no pages.")
        val contentLimit = MAX_TEXT_CHARS - TRUNCATION_NOTICE.length - OCR_UNAVAILABLE_NOTICE.length
        val pageTexts = mutableListOf<String>()
        val scannedPageIndexes = mutableListOf<Int>()
        var usedCharacters = 0
        val pageCount = pdfPageCountToExtract(pdf.numberOfPages)
        var truncated = pdf.numberOfPages > pageCount

        for (pageNumber in 1..pageCount) {
            val separatorLength = if (usedCharacters > 0) 2 else 0
            val remaining = (contentLimit - usedCharacters - separatorLength).coerceAtLeast(0)
            if (remaining == 0) {
                truncated = true
                break
            }
            val writer = LimitedTextWriter(remaining)
            val stripper = com.tom_roush.pdfbox.text.PDFTextStripper().apply {
                startPage = pageNumber
                endPage = pageNumber
            }
            stripper.writeText(pdf, writer)
            val pageText = writer.value().trim()
            pageTexts += pageText
            if (pageText.isBlank()) {
                scannedPageIndexes += pageNumber - 1
            } else {
                usedCharacters += pageText.length + separatorLength
            }
            if (writer.wasTruncated) {
                truncated = true
                break
            }
        }
        if (pageTexts.size < pageCount) truncated = true

        var ocrUnavailable = false
        if (scannedPageIndexes.isNotEmpty()) {
            if (scannedPageIndexes.size > MAX_OCR_PAGES) truncated = true
            val pagesToRecognize = scannedPageIndexes.take(MAX_OCR_PAGES)
            try {
                PdfOcrSession.open(context, pdfFile).use { ocr ->
                    for (pageIndex in pagesToRecognize) {
                        val recognized = ocr.recognizePage(pageIndex).trim()
                        if (recognized.isBlank()) continue
                        val separatorLength = if (usedCharacters > 0) 2 else 0
                        val remaining = (contentLimit - usedCharacters - separatorLength).coerceAtLeast(0)
                        if (remaining == 0) {
                            truncated = true
                            break
                        }
                        val acceptedText = recognized.take(remaining)
                        pageTexts[pageIndex] = acceptedText
                        usedCharacters += acceptedText.length + separatorLength
                        if (acceptedText.length < recognized.length) {
                            truncated = true
                            break
                        }
                    }
                }
            } catch (error: AttachmentReadException) {
                if (pageTexts.none { it.isNotBlank() }) throw error
                ocrUnavailable = true
            } catch (error: Exception) {
                if (pageTexts.none { it.isNotBlank() }) {
                    throw AttachmentReadException("Offline OCR could not be started for this PDF.", error)
                }
                ocrUnavailable = true
            }
        }

        val extracted = pageTexts.filter { it.isNotBlank() }.joinToString("\n\n").trim()
        if (extracted.isBlank()) {
            throw AttachmentReadException("No readable text was found in this PDF.")
        }
        val notices = buildString {
            if (ocrUnavailable) append(OCR_UNAVAILABLE_NOTICE)
            if (truncated) {
                append(TRUNCATION_NOTICE)
                if (pageTexts.size < pdf.numberOfPages) {
                    append("\n[Read pages 1-${pageTexts.size} of ${pdf.numberOfPages}.]")
                }
            }
        }
        return extracted.take((MAX_TEXT_CHARS - notices.length).coerceAtLeast(0)) + notices
    }
}

private class PdfOcrSession private constructor(
    private val descriptor: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
    private val tess: TessBaseAPI
) : java.io.Closeable {
    fun recognizePage(pageIndex: Int): String {
        if (pageIndex !in 0 until renderer.pageCount) return ""
        renderer.openPage(pageIndex).use { page ->
            val scale = minOf(2f, MAX_OCR_PAGE_EDGE.toFloat() / max(page.width, page.height).coerceAtLeast(1))
            val bitmapWidth = (page.width * scale).roundToInt().coerceAtLeast(1)
            val bitmapHeight = (page.height * scale).roundToInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888)
            try {
                Canvas(bitmap).drawColor(Color.WHITE)
                val transform = Matrix().apply { setScale(scale, scale) }
                page.render(bitmap, null, transform, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                tess.setImage(bitmap)
                return tess.getUTF8Text().orEmpty()
            } finally {
                tess.clear()
                bitmap.recycle()
            }
        }
    }

    override fun close() {
        try {
            tess.recycle()
        } finally {
            try {
                renderer.close()
            } finally {
                descriptor.close()
            }
        }
    }

    companion object {
        fun open(context: Context, pdfFile: File): PdfOcrSession {
            val descriptor = try {
                ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
            } catch (error: Exception) {
                throw AttachmentReadException("Could not open scanned PDF pages for OCR.", error)
            }
            var renderer: PdfRenderer? = null
            var tess: TessBaseAPI? = null
            try {
                val dataPath = installOcrModels(context)
                val openedRenderer = PdfRenderer(descriptor)
                renderer = openedRenderer
                val openedTess = TessBaseAPI()
                tess = openedTess
                if (!openedTess.init(dataPath.absolutePath, "fas+eng", TessBaseAPI.OEM_LSTM_ONLY)) {
                    throw AttachmentReadException("Offline OCR could not be initialized.")
                }
                return PdfOcrSession(descriptor, openedRenderer, openedTess)
            } catch (error: Exception) {
                runCatching { tess?.recycle() }
                runCatching { renderer?.close() }
                runCatching { descriptor.close() }
                if (error is AttachmentReadException) throw error
                throw AttachmentReadException("Offline OCR could not be initialized.", error)
            }
        }
    }
}

private fun installOcrModels(context: Context): File = synchronized(OCR_DATA_LOCK) {
    val root = File(context.filesDir, "ariai-ocr")
    val tessData = File(root, "tessdata")
    if (!tessData.isDirectory && !tessData.mkdirs()) {
        throw AttachmentReadException("Offline OCR data could not be prepared.")
    }
    OCR_MODEL_SIZES.forEach { (fileName, expectedSize) ->
        val target = File(tessData, fileName)
        if (target.isFile && target.length() == expectedSize) return@forEach
        val temporary = File(tessData, "$fileName.tmp")
        try {
            context.assets.open("tessdata/$fileName").use { input ->
                temporary.outputStream().buffered().use { output -> input.copyTo(output) }
            }
            if (temporary.length() != expectedSize) {
                temporary.delete()
                throw AttachmentReadException("Offline OCR data could not be installed.")
            }
            if (target.exists() && !target.delete()) {
                temporary.delete()
                throw AttachmentReadException("Offline OCR data could not be installed.")
            }
            if (!temporary.renameTo(target)) {
                temporary.delete()
                throw AttachmentReadException("Offline OCR data could not be installed.")
            }
        } catch (error: Exception) {
            temporary.delete()
            if (error is AttachmentReadException) throw error
            throw AttachmentReadException("Offline OCR data could not be installed.", error)
        }
    }
    root
}

/** Wraps a bitmap from the camera preview as an image attachment. */
fun bitmapAttachment(bitmap: Bitmap, name: String = "camera.webp"): Attachment {
    val scaled = scaleDown(bitmap)
    return try {
        imageAttachment(scaled, name)
    } finally {
        if (scaled !== bitmap) scaled.recycle()
    }
}

internal fun imageAttachment(bitmap: Bitmap, name: String): Attachment {
    val out = ByteArrayOutputStream()
    @Suppress("DEPRECATION")
    bitmap.compress(Bitmap.CompressFormat.WEBP, 82, out)
    val webpName = name.substringBeforeLast('.', name).ifBlank { "image" } + ".webp"
    return Attachment(
        type = AttachmentType.IMAGE,
        name = webpName,
        mimeType = "image/webp",
        base64Data = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    )
}

internal fun decodeScaled(context: Context, uri: Uri): Bitmap? =
    decodeSampledBitmapFromUriBlocking(context, uri, maxDimension = MAX_IMAGE_EDGE)

private fun scaleDown(bitmap: Bitmap): Bitmap {
    val longest = maxOf(bitmap.width, bitmap.height)
    if (longest <= MAX_IMAGE_EDGE) return bitmap
    val ratio = MAX_IMAGE_EDGE.toFloat() / longest
    return Bitmap.createScaledBitmap(
        bitmap,
        (bitmap.width * ratio).toInt().coerceAtLeast(1),
        (bitmap.height * ratio).toInt().coerceAtLeast(1),
        true
    )
}

internal fun attachmentDisplayName(context: Context, uri: Uri): String? =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }
