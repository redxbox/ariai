package com.ariai.app.data.remote

import java.io.IOException
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

internal const val GITHUB_MAX_FILE_BYTES = 48 * 1024L

private val SENSITIVE_GITHUB_NAMES = setOf(
    ".git-credentials", ".netrc", ".npmrc", ".pypirc", ".ssh", "id_rsa", "id_ed25519", "id_ecdsa",
    "authorized_keys", "credentials.json", "secrets.json"
)

private fun hasInvalidGitHubPathSegments(path: String): Boolean =
    path.split('/').any { it == ".." || it.isBlank() }

internal fun normalizeGitHubFolderPath(rawPathPrefix: String?): String? {
    val path = rawPathPrefix?.trim()?.trim('/')?.takeIf { it.isNotBlank() }
    if (path != null && (path.length > 500 || hasInvalidGitHubPathSegments(path))) {
        throw IOException("Invalid repository folder path")
    }
    return path
}

internal fun normalizeGitHubFilePath(rawPath: String): String {
    val path = rawPath.trim().removePrefix("/")
    if (path.isBlank() || path.length > 500 || hasInvalidGitHubPathSegments(path)) {
        throw IOException("Invalid repository path")
    }
    return path
}

private fun hasSensitiveGitHubName(name: String): Boolean =
    name.startsWith(".env") || name.contains("secret") || name.contains("credential") ||
        name in SENSITIVE_GITHUB_NAMES

private fun hasSensitiveGitHubExtension(name: String): Boolean =
    name.endsWith(".pem") || name.endsWith(".key") || name.endsWith(".p12") ||
        name.endsWith(".pfx") || name.endsWith(".jks") || name.endsWith(".keystore")

private fun isSensitiveGitHubSegment(segment: String): Boolean {
    val name = segment.lowercase()
    return hasSensitiveGitHubName(name) || hasSensitiveGitHubExtension(name)
}

internal fun isSensitiveGitHubPath(path: String): Boolean =
    path.split('/').any(::isSensitiveGitHubSegment)

internal fun requireGitHubFilePathAllowed(path: String) {
    if (isSensitiveGitHubPath(path)) {
        throw IOException("Sensitive files are not available through the repository reader")
    }
}

private fun matchesGitHubPathPrefix(path: String, pathPrefix: String?): Boolean =
    pathPrefix == null || path == pathPrefix || path.startsWith("$pathPrefix/")

private fun gitHubTreePath(item: JSONObject?, pathPrefix: String?): String? {
    if (item == null || item.optString("type") != "blob") return null
    val path = item.optString("path").takeIf { it.isNotBlank() } ?: return null
    if (!matchesGitHubPathPrefix(path, pathPrefix)) return null
    val size = item.optLong("size", -1L)
    return "$path${if (size >= 0) "  ($size bytes)" else ""}"
}

internal fun gitHubTreePaths(tree: JSONArray, pathPrefix: String?): List<String> =
    (0 until tree.length()).mapNotNull { index ->
        gitHubTreePath(tree.optJSONObject(index), pathPrefix)
    }

private fun validateGitHubFileMetadata(content: JSONObject) {
    val size = content.optLong("size", -1L)
    if (size > GITHUB_MAX_FILE_BYTES) throw IOException("File is larger than ${GITHUB_MAX_FILE_BYTES / 1024} KB")
    if (content.optString("type") != "file") throw IOException("The requested path is not a file")
    if (content.optString("encoding") != "base64") {
        throw IOException("GitHub did not return text content for this file")
    }
}

private fun decodeGitHubBase64(encoded: String): ByteArray =
    try {
        Base64.getDecoder().decode(encoded)
    } catch (e: Exception) {
        throw IOException("Could not decode file contents", e)
    }

private fun isBinaryGitHubCharacter(character: Char): Boolean =
    character.code < 0x20 && character != '\n' && character != '\r' && character != '\t'

private fun decodeGitHubText(bytes: ByteArray): String {
    val text = bytes.toString(Charsets.UTF_8)
    if (text.any(::isBinaryGitHubCharacter)) {
        throw IOException("Binary files cannot be read as source text")
    }
    return text
}

/** Validate and decode a GitHub contents response without changing its error order. */
internal fun decodeGitHubFileContent(content: JSONObject): String {
    validateGitHubFileMetadata(content)
    val encoded = content.optString("content").replace("\n", "").replace("\r", "")
    val bytes = decodeGitHubBase64(encoded)
    if (bytes.size.toLong() > GITHUB_MAX_FILE_BYTES) {
        throw IOException("File is larger than ${GITHUB_MAX_FILE_BYTES / 1024} KB")
    }
    return decodeGitHubText(bytes)
}
