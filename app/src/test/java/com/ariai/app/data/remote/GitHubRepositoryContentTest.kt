package com.ariai.app.data.remote

import java.io.IOException
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class GitHubRepositoryContentTest {
    @Test
    fun `normalizes paths and rejects traversal or blank segments`() {
        assertEquals("app/src", normalizeGitHubFolderPath(" /app/src/ "))
        assertNull(normalizeGitHubFolderPath(" / "))
        assertEquals("app/src/Main.kt", normalizeGitHubFilePath(" /app/src/Main.kt"))

        val folderError = assertThrows(IOException::class.java) {
            normalizeGitHubFolderPath("app/../src")
        }
        assertEquals("Invalid repository folder path", folderError.message)
        val fileError = assertThrows(IOException::class.java) {
            normalizeGitHubFilePath("app//Main.kt")
        }
        assertEquals("Invalid repository path", fileError.message)
    }

    @Test
    fun `blocks sensitive files case insensitively but allows source paths`() {
        val sensitivePaths = listOf(".env", "config/SECRET.json", "keys/id_rsa", "cert.pem", "store.jks")
        sensitivePaths.forEach { path ->
            val error = assertThrows(IOException::class.java) {
                requireGitHubFilePathAllowed(path)
            }
            assertEquals("Sensitive files are not available through the repository reader", error.message)
        }
        requireGitHubFilePathAllowed("app/src/main.kt")
    }

    @Test
    fun `filters tree entries while preserving order and size formatting`() {
        val tree = JSONArray()
            .put(JSONObject().put("type", "blob").put("path", "app/A.kt").put("size", 12))
            .put(JSONObject().put("type", "tree").put("path", "app/ignored"))
            .put(JSONObject().put("type", "blob").put("path", "app/B.kt"))
            .put(JSONObject().put("type", "blob").put("path", "other/C.kt").put("size", 4))
            .put(JSONObject().put("type", "blob").put("path", ""))

        assertEquals(
            listOf("app/A.kt  (12 bytes)", "app/B.kt"),
            gitHubTreePaths(tree, "app")
        )
    }

    @Test
    fun `decodes base64 content with embedded line breaks`() {
        val content = validContent("hello").put(
            "content",
            Base64.getEncoder().encodeToString("hello".toByteArray()).chunked(4).joinToString("\n")
        )
        assertEquals("hello", decodeGitHubFileContent(content))
    }

    @Test
    fun `retains metadata and decoding errors`() {
        val wrongType = assertThrows(IOException::class.java) {
            decodeGitHubFileContent(validContent("x").put("type", "dir"))
        }
        assertEquals("The requested path is not a file", wrongType.message)

        val wrongEncoding = assertThrows(IOException::class.java) {
            decodeGitHubFileContent(validContent("x").put("encoding", "utf-8"))
        }
        assertEquals("GitHub did not return text content for this file", wrongEncoding.message)

        val invalidBase64 = assertThrows(IOException::class.java) {
            decodeGitHubFileContent(validContent("x").put("content", "%%%"))
        }
        assertEquals("Could not decode file contents", invalidBase64.message)
    }

    @Test
    fun `rejects declared content over the size limit`() {
        val error = assertThrows(IOException::class.java) {
            decodeGitHubFileContent(validContent("x").put("size", GITHUB_MAX_FILE_BYTES + 1))
        }
        assertEquals("File is larger than 48 KB", error.message)
    }

    @Test
    fun `rejects binary content and decoded data over the size limit`() {
        val binary = assertThrows(IOException::class.java) {
            decodeGitHubFileContent(contentForBytes(byteArrayOf(0x41, 0x00, 0x42)))
        }
        assertEquals("Binary files cannot be read as source text", binary.message)

        val oversized = assertThrows(IOException::class.java) {
            decodeGitHubFileContent(
                validContent("x").put(
                    "content",
                    Base64.getEncoder().encodeToString(ByteArray(GITHUB_MAX_FILE_BYTES.toInt() + 1))
                )
            )
        }
        assertEquals("File is larger than 48 KB", oversized.message)
    }

    private fun validContent(text: String): JSONObject {
        val bytes = text.toByteArray()
        return JSONObject()
            .put("size", bytes.size)
            .put("type", "file")
            .put("encoding", "base64")
            .put("content", Base64.getEncoder().encodeToString(bytes))
    }

    private fun contentForBytes(bytes: ByteArray): JSONObject =
        validContent("x").put("content", Base64.getEncoder().encodeToString(bytes))
}
