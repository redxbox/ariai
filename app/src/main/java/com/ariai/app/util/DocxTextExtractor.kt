package com.ariai.app.util

import android.util.Xml
import java.io.InputStream
import java.util.zip.ZipInputStream
import org.xmlpull.v1.XmlPullParser

private const val MAX_DOCX_XML_BYTES = 5 * 1024 * 1024
private const val MAX_DOCX_EXPANDED_BYTES = 40L * 1024 * 1024

internal fun extractDocxText(
    input: InputStream,
    parserFactory: () -> XmlPullParser = { Xml.newPullParser() }
): String {
    return DocxTextExtractor(parserFactory).extract(input)
}

/** Reads the document part and coordinates XML parsing without mixing ZIP and formatting logic. */
private class DocxTextExtractor(private val parserFactory: () -> XmlPullParser) {
    fun extract(input: InputStream): String {
        val xml = readDocumentXml(input)
        val parser = parserFactory()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        runCatching { parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
        parser.setInput(xml.inputStream(), "UTF-8")
        return parseDocument(parser)
    }

    private fun readDocumentXml(input: InputStream): ByteArray {
        return input.use { source ->
            ZipInputStream(source.buffered()).use { zip -> readDocumentXml(zip) }
        }
    }

    private fun readDocumentXml(zip: ZipInputStream): ByteArray {
        var expandedBytes = 0L
        while (true) {
            val entry = zip.nextEntry ?: break
            if (entry.isDirectory) continue
            if (entry.name == "word/document.xml") {
                return readZipEntryBounded(zip, MAX_DOCX_XML_BYTES, "The DOCX document XML is too large.")
            }
            expandedBytes = skipEntry(zip, expandedBytes)
            zip.closeEntry()
        }
        throw AttachmentReadException("This DOCX file has no document.xml content.")
    }

    private fun skipEntry(zip: ZipInputStream, initialExpandedBytes: Long): Long {
        var expandedBytes = initialExpandedBytes
        val buffer = ByteArray(8192)
        while (true) {
            val count = zip.read(buffer)
            if (count < 0) break
            expandedBytes += count
            if (expandedBytes > MAX_DOCX_EXPANDED_BYTES) {
                throw AttachmentReadException("The DOCX document expands beyond the supported size.")
            }
        }
        return expandedBytes
    }

    private fun parseDocument(parser: XmlPullParser): String {
        val builder = DocxTextBuilder(MAX_TEXT_CHARS - TRUNCATION_NOTICE.length)
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (builder.isFull()) break
            event = parseNextEvent(parser, event, builder)
        }
        return builder.finish(event)
    }

    private fun parseNextEvent(parser: XmlPullParser, event: Int, builder: DocxTextBuilder): Int {
        val tag = tagFor(parser, event)
        when (event) {
            XmlPullParser.START_TAG -> parseStartTag(parser, tag, builder)
            XmlPullParser.END_TAG -> builder.endTag(tag)
        }
        return parser.next()
    }

    private fun tagFor(parser: XmlPullParser, event: Int): String {
        return when (event) {
            XmlPullParser.START_TAG, XmlPullParser.END_TAG -> parser.name.substringAfter(':')
            else -> ""
        }
    }

    private fun parseStartTag(parser: XmlPullParser, tag: String, builder: DocxTextBuilder) {
        val text = if (tag == "t") parser.nextText() else ""
        builder.startTag(tag, text)
    }
}

/** Mutable formatting state for one DOCX parse; each XML transition has a small, explicit operation. */
private class DocxTextBuilder(maxChars: Int) {
    private val maxChars = maxChars.coerceAtLeast(0)
    private val text = StringBuilder()
    private val rowHasCells = mutableListOf<Boolean>()
    private var tableDepth = 0
    private var truncated = false

    fun isFull(): Boolean {
        return text.length >= maxChars
    }

    fun startTag(tag: String, value: String) {
        when (tag) {
            "tbl" -> startTable()
            "tr" -> startRow()
            "tc" -> startCell()
            "p" -> startParagraph()
            "t" -> appendLimited(value)
            "tab" -> appendLimited("\t")
            "br", "cr" -> appendLimited("\n")
        }
    }

    fun endTag(tag: String) {
        when (tag) {
            "tr" -> endRow()
            "tbl" -> endTable()
        }
    }

    fun finish(event: Int): String {
        if (event != XmlPullParser.END_DOCUMENT) truncated = true
        val extracted = text.toString().trim()
        if (extracted.isBlank()) {
            throw AttachmentReadException("No text was found in this DOCX document.")
        }
        if (truncated) return extracted + TRUNCATION_NOTICE
        return extracted
    }

    private fun startTable() {
        if (tableDepth == 0) appendLineBreakIfNeeded()
        tableDepth++
    }

    private fun startRow() {
        if (tableDepth == 0) return
        appendLineBreakIfNeeded()
        rowHasCells += false
    }

    private fun startCell() {
        if (tableDepth == 0) return
        if (rowHasCells.isEmpty()) return
        val rowIndex = rowHasCells.lastIndex
        if (rowHasCells[rowIndex]) appendLimited("\t")
        rowHasCells[rowIndex] = true
    }

    private fun startParagraph() {
        if (text.isEmpty()) return
        when (text.last()) {
            '\n', '\t' -> return
        }
        appendLimited("\n")
    }

    private fun endRow() {
        if (tableDepth == 0) return
        if (rowHasCells.isNotEmpty()) rowHasCells.removeAt(rowHasCells.lastIndex)
        appendLineBreakIfNeeded()
    }

    private fun endTable() {
        tableDepth = (tableDepth - 1).coerceAtLeast(0)
        if (tableDepth == 0) appendLineBreakIfNeeded()
    }

    private fun appendLineBreakIfNeeded() {
        if (text.isEmpty()) return
        if (text.last() == '\n') return
        appendLimited("\n")
    }

    private fun appendLimited(value: String) {
        val remaining = (maxChars - text.length).coerceAtLeast(0)
        val accepted = minOf(value.length, remaining)
        if (accepted > 0) text.append(value, 0, accepted)
        if (accepted < value.length) truncated = true
    }
}
