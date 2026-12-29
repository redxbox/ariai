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

/** Immutable values captured before reading, preserving the original resolver/query order. */
internal class AttachmentReadRequest(
    val context: Context,
    val uri: Uri,
    val extractedDocumentText: String? = null
) {
    val resolver: ContentResolver = context.contentResolver
    val mime: String = resolver.getType(uri) ?: "application/octet-stream"
    val name: String = attachmentDisplayName(context, uri) ?: "file"
}

private enum class AttachmentKind {
    IMAGE,
    PDF,
    DOCX,
    TEXT,
    AUDIO,
    VIDEO,
    FALLBACK_TEXT
}

private val AttachmentReadRequest.extension: String
    get() = name.substringAfterLast('.', "")

private val AttachmentReadRequest.isPdf: Boolean
    get() = mime == "application/pdf" || extension.equals("pdf", ignoreCase = true)

private val AttachmentReadRequest.isDocx: Boolean
    get() = mime == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" ||
        extension.equals("docx", ignoreCase = true)

private val AttachmentReadRequest.isText: Boolean
    get() = mime.startsWith("text/") || mime == "application/json" || extension.lowercase() in TEXT_EXTENSIONS

private val AttachmentReadRequest.isAudio: Boolean
    get() = mime.startsWith("audio/") || extension.lowercase() in AUDIO_EXTENSIONS

private fun classifyAttachment(request: AttachmentReadRequest): AttachmentKind = when {
    request.mime.startsWith("image/") -> AttachmentKind.IMAGE
    request.isPdf -> AttachmentKind.PDF
    request.isDocx -> AttachmentKind.DOCX
    request.isText -> AttachmentKind.TEXT
    request.isAudio -> AttachmentKind.AUDIO
    request.mime.startsWith("video/") -> AttachmentKind.VIDEO
    else -> AttachmentKind.FALLBACK_TEXT
}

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

private fun textAttachmentResult(
    request: AttachmentReadRequest,
    type: AttachmentType,
    mimeType: String,
    text: String
): ReadResult = ReadResult.Ok(
    Attachment(
        type = type,
        name = request.name,
        mimeType = mimeType,
        textContent = text
    )
)

private fun readTextHead(request: AttachmentReadRequest): ByteArray? =
    request.resolver.openInputStream(request.uri)?.use { input ->
        val buffer = ByteArray(8192)
        val count = input.read(buffer)
        if (count <= 0) ByteArray(0) else buffer.copyOf(count)
    }

private fun readUtf8TextBounded(request: AttachmentReadRequest): String? =
    request.resolver.openInputStream(request.uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
        reader.readTextBounded(MAX_TEXT_CHARS)
    }

/** Accepts otherwise unknown files only when their contents look like UTF-8 text. */
private fun readAsTextIfPossible(request: AttachmentReadRequest): ReadResult {
    val head = readTextHead(request) ?: return ReadResult.Error(tx("Could not open this file."))
    val binaryMessage = tx("This file is binary and cannot be read as text. Choose an image, video, audio, PDF, DOCX, or text file.")
    if (head.any { it == 0.toByte() }) return ReadResult.Error(binaryMessage)
    val text = readUtf8TextBounded(request) ?: return ReadResult.Error(tx("Could not open this file."))
    // Replacement characters mean the bytes were not UTF-8 text.
    if (text.isNotEmpty() && text.count { it == '\uFFFD' } * 50 > text.length) return ReadResult.Error(binaryMessage)
    return textAttachmentResult(request, AttachmentType.TEXT, request.mime, text)
}

private fun readImageAttachment(request: AttachmentReadRequest): ReadResult {
    val bitmap = decodeScaled(request.context, request.uri)
        ?: return ReadResult.Error(tx("Could not read this image."))
    val attachment = try {
        imageAttachment(bitmap, request.name)
    } finally {
        bitmap.recycle()
    }
    return ReadResult.Ok(attachment)
}

private fun readPdfAttachment(request: AttachmentReadRequest): ReadResult {
    val text = request.extractedDocumentText ?: extractPdfText(request.context, request.uri)
    return textAttachmentResult(request, AttachmentType.PDF, "application/pdf", text)
}

private fun readDocxAttachment(request: AttachmentReadRequest): ReadResult {
    val text = request.extractedDocumentText ?: extractDocxText(
        request.resolver.openInputStream(request.uri)
            ?: return ReadResult.Error(tx("Could not open this file."))
    )
    return textAttachmentResult(
        request,
        AttachmentType.DOCX,
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        text
    )
}

private fun readTextAttachment(request: AttachmentReadRequest): ReadResult {
    val text = request.resolver.openInputStream(request.uri)?.bufferedReader()?.use { reader ->
        reader.readTextBounded(MAX_TEXT_CHARS)
    } ?: return ReadResult.Error(tx("Could not open this file."))
    return textAttachmentResult(request, AttachmentType.TEXT, request.mime, text.take(MAX_TEXT_CHARS))
}

private enum class MediaSizeError(val message: String) {
    AUDIO("Audio is larger than 15 MB"),
    VIDEO("Video is larger than 12 MB")
}

private fun mediaSizeError(error: MediaSizeError): ReadResult.Error = when (error) {
    MediaSizeError.AUDIO -> ReadResult.Error(tx("Audio is larger than 15 MB"))
    MediaSizeError.VIDEO -> ReadResult.Error(tx("Video is larger than 12 MB"))
}

private data class MediaSpec(
    val type: AttachmentType,
    val mimeType: String,
    val maxBytes: Long,
    val sizeError: MediaSizeError
)

private fun readMediaAttachment(request: AttachmentReadRequest, spec: MediaSpec): ReadResult {
    val size = request.resolver.openAssetFileDescriptor(request.uri, "r")?.use { it.length } ?: -1L
    if (size > spec.maxBytes) return mediaSizeError(spec.sizeError)
    val bytes = request.resolver.openInputStream(request.uri)?.use { input ->
        readBytesBounded(input, spec.maxBytes, spec.sizeError.message)
    } ?: return ReadResult.Error(tx("Could not open this file."))
    // Bounded reads normally make this unreachable; keep the defensive post-read check shared.
    if (bytes.size > spec.maxBytes) return mediaSizeError(spec.sizeError)
    return ReadResult.Ok(
        Attachment(
            type = spec.type,
            name = request.name,
            mimeType = spec.mimeType,
            base64Data = Base64.encodeToString(bytes, Base64.NO_WRAP)
        )
    )
}

private fun readAudioAttachment(request: AttachmentReadRequest): ReadResult {
    val audioMime = if (request.mime.startsWith("audio/")) request.mime else audioMimeFor(request.name)
    return readMediaAttachment(
        request,
        MediaSpec(AttachmentType.AUDIO, audioMime, MAX_AUDIO_BYTES, MediaSizeError.AUDIO)
    )
}

private fun readVideoAttachment(request: AttachmentReadRequest): ReadResult = readMediaAttachment(
    request,
    MediaSpec(AttachmentType.VIDEO, request.mime, MAX_VIDEO_BYTES, MediaSizeError.VIDEO)
)

private fun readAttachmentOrThrow(request: AttachmentReadRequest): ReadResult = when (classifyAttachment(request)) {
    AttachmentKind.IMAGE -> readImageAttachment(request)
    AttachmentKind.PDF -> readPdfAttachment(request)
    AttachmentKind.DOCX -> readDocxAttachment(request)
    AttachmentKind.TEXT -> readTextAttachment(request)
    AttachmentKind.AUDIO -> readAudioAttachment(request)
    AttachmentKind.VIDEO -> readVideoAttachment(request)
    AttachmentKind.FALLBACK_TEXT -> readAsTextIfPossible(request)
}

internal fun readAttachmentOnIo(request: AttachmentReadRequest): ReadResult = try {
    readAttachmentOrThrow(request)
} catch (e: AttachmentReadException) {
    ReadResult.Error(tx(e.message ?: "Could not read this document."))
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (e: Exception) {
    ReadResult.Error(tx("Could not read this file."))
}
