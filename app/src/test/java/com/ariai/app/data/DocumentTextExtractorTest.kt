package com.ariai.app.data

import com.ariai.app.util.AttachmentReadException
import com.ariai.app.util.MAX_TEXT_CHARS
import com.ariai.app.util.TRUNCATION_NOTICE
import com.ariai.app.util.extractDocxText
import com.ariai.app.util.pdfPageCountToExtract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kxml2.io.KXmlParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocumentTextExtractorTest {
    @Test
    fun detectsPdfAndDocxByMimeTypeOrFilename() {
        assertTrue(DocumentTextExtractor.isSupportedDocument("application/pdf", "report.bin"))
        assertTrue(DocumentTextExtractor.isSupportedDocument("application/octet-stream", "report.PDF"))
        assertTrue(
            DocumentTextExtractor.isSupportedDocument(
                DocumentTextExtractor.DOCX_MIME_TYPE,
                "document.bin"
            )
        )
        assertTrue(DocumentTextExtractor.isSupportedDocument("application/octet-stream", "document.docx"))
        assertFalse(DocumentTextExtractor.isSupportedDocument("text/plain", "notes.txt"))
    }

    @Test
    fun extractsParagraphsAndTableCellsFromDocxZipInJvmUnitTest() {
        val documentXml = """<?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p><w:r><w:t>Hello &amp; world</w:t></w:r></w:p>
                <w:p><w:r><w:t>Second</w:t><w:tab/><w:t>line</w:t></w:r></w:p>
                <w:tbl>
                  <w:tr>
                    <w:tc><w:p><w:r><w:t>Fruit</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>Count</w:t></w:r></w:p></w:tc>
                  </w:tr>
                  <w:tr>
                    <w:tc><w:p><w:r><w:t>Apple</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>3</w:t></w:r></w:p></w:tc>
                  </w:tr>
                </w:tbl>
              </w:body>
            </w:document>
        """.trimIndent()
        val archive = docxArchive(documentXml)

        val extracted = extractDocxText(ByteArrayInputStream(archive)) { KXmlParser() }

        assertEquals("Hello & world\nSecond\tline\nFruit\tCount\nApple\t3", extracted)
    }

    @Test
    fun preservesInlineBreaksAndEmptyParagraphTransitions() {
        val extracted = extractDocumentBody(
            "<w:p><w:r><w:t>A</w:t><w:br/><w:t>B</w:t><w:cr/><w:t>C</w:t></w:r></w:p>" +
                "<w:p/><w:p><w:r><w:t>D</w:t></w:r></w:p>"
        )

        assertEquals("A\nB\nC\nD", extracted)
    }

    @Test
    fun preservesDocxTruncationNoticeAndCharacterBudget() {
        val extracted = extractDocumentBody(
            "<w:p><w:r><w:t>${"x".repeat(MAX_TEXT_CHARS)}</w:t></w:r></w:p>"
        )

        val expectedText = "x".repeat(MAX_TEXT_CHARS - TRUNCATION_NOTICE.length)
        assertEquals(expectedText + TRUNCATION_NOTICE, extracted)
    }

    @Test
    fun rejectsArchiveWithoutDocumentXml() {
        val archive = zipArchive(
            listOf("[Content_Types].xml" to "<Types/>".toByteArray(StandardCharsets.UTF_8))
        )

        val error = assertThrows(AttachmentReadException::class.java) {
            extractDocxText(ByteArrayInputStream(archive)) { KXmlParser() }
        }

        assertEquals("This DOCX file has no document.xml content.", error.message)
    }

    @Test
    fun pdfPageLimitUsesOnlyTheConfiguredLeadingPages() {
        assertEquals(200, pdfPageCountToExtract(240))
        assertEquals(12, pdfPageCountToExtract(240, maximumPages = 12))
        assertEquals(0, pdfPageCountToExtract(-1))
        assertEquals(0, pdfPageCountToExtract(10, maximumPages = -4))
    }

    private fun extractDocumentBody(body: String): String {
        val documentXml = """<?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>$body</w:body>
            </w:document>
        """.trimIndent()
        return extractDocxText(ByteArrayInputStream(docxArchive(documentXml))) { KXmlParser() }
    }

    private fun docxArchive(documentXml: String): ByteArray = zipArchive(
        listOf(
            "[Content_Types].xml" to "<Types/>".toByteArray(StandardCharsets.UTF_8),
            "word/document.xml" to documentXml.toByteArray(StandardCharsets.UTF_8)
        )
    )

    private fun zipArchive(entries: List<Pair<String, ByteArray>>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output, StandardCharsets.UTF_8).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }
}
