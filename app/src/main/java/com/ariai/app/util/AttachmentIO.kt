package com.ariai.app.util

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.Reader
import java.io.Writer

internal const val MAX_TEXT_CHARS = 60_000
internal const val TRUNCATION_NOTICE = "\n[Extracted text truncated to fit the response context.]"

internal class AttachmentReadException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Reads at most [maxChars] characters while preserving the source reader's charset decoding. */
internal fun Reader.readTextBounded(maxChars: Int): String {
    val result = StringBuilder()
    val buffer = CharArray(4096)
    while (result.length < maxChars) {
        val count = read(buffer, 0, minOf(buffer.size, maxChars - result.length))
        if (count < 0) break
        result.append(buffer, 0, count)
    }
    return result.toString()
}

internal fun readBytesBounded(input: InputStream, maxBytes: Long, message: String): ByteArray {
    val output = ByteArrayOutputStream()
    copyBounded(input, output, maxBytes, message)
    return output.toByteArray()
}

internal fun readZipEntryBounded(input: InputStream, maxBytes: Int, message: String): ByteArray =
    readBytesBounded(input, maxBytes.toLong(), message)

internal fun copyBounded(input: InputStream, output: OutputStream, maxBytes: Long, message: String) {
    val buffer = ByteArray(8192)
    var total = 0L
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        total += count
        if (total > maxBytes) throw AttachmentReadException(message)
        output.write(buffer, 0, count)
    }
}

internal class LimitedTextWriter(private val maxChars: Int) : Writer() {
    private val result = StringBuilder()
    var wasTruncated: Boolean = false
        private set

    override fun write(chars: CharArray, offset: Int, length: Int) {
        val remaining = (maxChars - result.length).coerceAtLeast(0)
        val accepted = minOf(length, remaining)
        if (accepted > 0) result.append(chars, offset, accepted)
        if (accepted < length) wasTruncated = true
    }

    override fun flush() = Unit
    override fun close() = Unit
    fun value(): String = result.toString()
}
