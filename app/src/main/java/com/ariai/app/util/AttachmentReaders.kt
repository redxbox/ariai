package com.ariai.app.util

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.util.Base64
import com.ariai.app.data.models.Attachment
import com.ariai.app.data.models.AttachmentType
import com.ariai.app.util.tx
import kotlinx.coroutines.CancellationException

private const val MAX_AUDIO_BYTES = 15L * 1024 * 1024
private const val MAX_VIDEO_BYTES = 12L * 1024 * 1024
private val AUDIO_EXTENSIONS = setOf("mp3", "wav", "m4a", "aac", "ogg", "opus", "flac", "3gp")
private val TEXT_EXTENSIONS = setOf(
    "txt", "md", "json", "csv", "xml", "html", "kt", "java", "py", "js", "ts", "yaml", "yml", "log", "sql", "toml"
)

private fun audioMimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
    "mp3" -> "audio/mpeg"
    "wav" -> "audio/wav"
    "m4a" -> "audio/mp4"
    "aac" -> "audio/aac"
    "ogg", "opus" -> "audio/ogg"
    "flac" -> "audio/flac"
    "3gp" -> "audio/3gpp"
    else -> "application/octet-stream"
}

private fun readTextHead(resolver: ContentResolver, uri: Uri): ByteArray? =
    resolver.openInputStream(uri)?.use { input ->
        val buffer = ByteArray(8192)
        val count = input.read(buffer)
        if (count <= 0) ByteArray(0) else buffer.copyOf(count)
    }

private fun readUtf8TextBounded(resolver: ContentResolver, uri: Uri): String? =
    resolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
        reader.readTextBounded(MAX_TEXT_CHARS)
    }

/**
 * Any other file is accepted when it is plain text (code, config, logs, data files whose
 * MIME type Android reports as octet-stream). Binary files are refused with a clear message.
 */
private fun readAsTextIfPossible(
    resolver: ContentResolver,
    uri: Uri,
    name: String,
    mime: String
): ReadResult {
    val head = readTextHead(resolver, uri) ?: return ReadResult.Error(tx("Could not open this file."))
    val binaryMessage = tx("This file is binary and cannot be read as text. Choose an image, video, audio, PDF, DOCX, or text file.")
    if (head.any { it == 0.toByte() }) return ReadResult.Error(binaryMessage)
    val text = readUtf8TextBounded(resolver, uri) ?: return ReadResult.Error(tx("Could not open this file."))
    // Replacement characters mean the bytes were not UTF-8 text.
    if (text.isNotEmpty() && text.count { it == '\uFFFD' } * 50 > text.length) return ReadResult.Error(binaryMessage)
    return ReadResult.Ok(
        Attachment(
            type = AttachmentType.TEXT,
            name = name,
            mimeType = mime,
            textContent = text
        )
    )
}

private fun readImageAttachment(context: Context, uri: Uri, name: String): ReadResult {
    val bitmap = decodeScaled(context, uri) ?: return ReadResult.Error(tx("Could not read this image."))
    val attachment = try {
        imageAttachment(bitmap, name)
    } finally {
        bitmap.recycle()
    }
    return ReadResult.Ok(attachment)
}

private fun readPdfAttachment(
    context: Context,
    uri: Uri,
    name: String,
    extractedDocumentText: String?
): ReadResult {
    val text = extractedDocumentText ?: extractPdfText(context, uri)
    return ReadResult.Ok(Attachment(
        type = AttachmentType.PDF,
        name = name,
        mimeType = "application/pdf",
        textContent = text
    ))
}

private fun readDocxAttachment(
    resolver: ContentResolver,
    uri: Uri,
    name: String,
    extractedDocumentText: String?
): ReadResult {
    val text = extractedDocumentText ?: extractDocxText(
        resolver.openInputStream(uri) ?: return ReadResult.Error(tx("Could not open this file."))
    )
    return ReadResult.Ok(Attachment(
        type = AttachmentType.DOCX,
        name = name,
        mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        textContent = text
    ))
}

private fun readTextAttachment(
    resolver: ContentResolver,
    uri: Uri,
    name: String,
    mime: String
): ReadResult {
    val text = resolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
        reader.readTextBounded(MAX_TEXT_CHARS)
    } ?: return ReadResult.Error(tx("Could not open this file."))
    return ReadResult.Ok(
        Attachment(
            type = AttachmentType.TEXT,
            name = name,
            mimeType = mime,
            textContent = text.take(MAX_TEXT_CHARS)
        )
    )
}

private fun readAudioAttachment(
    resolver: ContentResolver,
    uri: Uri,
    name: String,
    mime: String
): ReadResult {
    val audioMime = if (mime.startsWith("audio/")) mime else audioMimeFor(name)
    val size = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
    if (size > MAX_AUDIO_BYTES) return ReadResult.Error(tx("Audio is larger than 15 MB"))
    val bytes = resolver.openInputStream(uri)?.use { input ->
        readBytesBounded(input, MAX_AUDIO_BYTES, "Audio is larger than 15 MB")
    } ?: return ReadResult.Error(tx("Could not open this file."))
    return ReadResult.Ok(
        Attachment(
            type = AttachmentType.AUDIO,
            name = name,
            mimeType = audioMime,
            base64Data = Base64.encodeToString(bytes, Base64.NO_WRAP)
        )
    )
}

private fun readVideoAttachment(
    resolver: ContentResolver,
    uri: Uri,
    name: String,
    mime: String
): ReadResult {
    val size = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
    if (size > MAX_VIDEO_BYTES) return ReadResult.Error(tx("Video is larger than 12 MB"))
    val bytes = resolver.openInputStream(uri)?.use { input ->
        readBytesBounded(input, MAX_VIDEO_BYTES, "Video is larger than 12 MB")
    } ?: return ReadResult.Error(tx("Could not open this file."))
    if (bytes.size > MAX_VIDEO_BYTES) return ReadResult.Error(tx("Video is larger than 12 MB"))
    return ReadResult.Ok(
        Attachment(
            type = AttachmentType.VIDEO,
            name = name,
            mimeType = mime,
            base64Data = Base64.encodeToString(bytes, Base64.NO_WRAP)
        )
    )
}

internal fun readAttachmentOnIo(context: Context, uri: Uri, extractedDocumentText: String?): ReadResult {
    val resolver = context.contentResolver
    val mime = resolver.getType(uri) ?: "application/octet-stream"
    val name = attachmentDisplayName(context, uri) ?: "file"
    return try {
        when {
            mime.startsWith("image/") -> readImageAttachment(context, uri, name)
            mime == "application/pdf" || name.substringAfterLast('.', "").equals("pdf", ignoreCase = true) ->
                readPdfAttachment(context, uri, name, extractedDocumentText)
            mime == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" ||
                name.substringAfterLast('.', "").equals("docx", ignoreCase = true) ->
                readDocxAttachment(resolver, uri, name, extractedDocumentText)
            mime.startsWith("text/") || mime == "application/json" ||
                name.substringAfterLast('.', "").lowercase() in TEXT_EXTENSIONS ->
                readTextAttachment(resolver, uri, name, mime)
            mime.startsWith("audio/") || name.substringAfterLast('.', "").lowercase() in AUDIO_EXTENSIONS ->
                readAudioAttachment(resolver, uri, name, mime)
            mime.startsWith("video/") -> readVideoAttachment(resolver, uri, name, mime)
            else -> readAsTextIfPossible(resolver, uri, name, mime)
        }
    } catch (e: AttachmentReadException) {
        ReadResult.Error(tx(e.message ?: "Could not read this document."))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        ReadResult.Error(tx("Could not read this file."))
    }
}
