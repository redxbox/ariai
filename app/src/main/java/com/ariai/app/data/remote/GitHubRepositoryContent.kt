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
private val SENSITIVE_GITHUB_EXTENSIONS = listOf(
    ".pem", ".key", ".p12", ".pfx", ".jks", ".keystore"
)

/** A normalized repository path and the segment rules shared by files and folders. */
private data class GitHubRepositoryPath(val value: String) {
    fun exceedsMaxLength(): Boolean {
        return value.length > 500
    }

    fun hasInvalidSegments(): Boolean {
        return segments().any { segment -> segment.isInvalid() }
    }

    fun isSensitive(): Boolean {
        return segments().any { segment -> segment.isSensitive() }
    }

    fun requireAllowed() {
        if (isSensitive()) {
            throw IOException("Sensitive files are not available through the repository reader")
        }
    }

    private fun segments(): List<GitHubPathSegment> {
        return value.split('/').map(::GitHubPathSegment)
    }
}

private data class GitHubPathSegment(val value: String) {
    fun isInvalid(): Boolean {
        if (value == "..") return true
        return value.isBlank()
    }

    fun isSensitive(): Boolean {
        val name = value.lowercase()
        if (name.startsWith(".env")) return true
        if (name.contains("secret")) return true
        if (name.contains("credential")) return true
        if (name in SENSITIVE_GITHUB_NAMES) return true
        for (extension in SENSITIVE_GITHUB_EXTENSIONS) {
            if (name.endsWith(extension)) return true
        }
        return false
    }
}

/** Raw folder input, including the client's trimming and validation error. */
private data class GitHubFolderPath(private val rawValue: String?) {
    fun normalize(): String? {
        val path = normalizedPath() ?: return null
        validate(path)
        return path.value
    }

    private fun normalizedPath(): GitHubRepositoryPath? {
        val value = rawValue?.trim()?.trim('/') ?: return null
        if (value.isBlank()) return null
        return GitHubRepositoryPath(value)
    }

    private fun validate(path: GitHubRepositoryPath) {
        if (path.exceedsMaxLength()) throw IOException("Invalid repository folder path")
        if (path.hasInvalidSegments()) throw IOException("Invalid repository folder path")
    }
}

/** Raw file input; only one leading slash is removed, as in the repository reader. */
private data class GitHubFilePath(private val rawValue: String) {
    fun normalize(): String {
        val path = GitHubRepositoryPath(rawValue.trim().removePrefix("/"))
        validate(path)
        return path.value
    }

    private fun validate(path: GitHubRepositoryPath) {
        if (path.value.isBlank()) throw IOException("Invalid repository path")
        if (path.exceedsMaxLength()) throw IOException("Invalid repository path")
        if (path.hasInvalidSegments()) throw IOException("Invalid repository path")
    }
}

/** An already normalized optional prefix used while filtering a tree. */
private data class GitHubPathPrefix(val value: String?)

internal fun normalizeGitHubFolderPath(rawPathPrefix: String?): String? {
    return GitHubFolderPath(rawPathPrefix).normalize()
}

internal fun normalizeGitHubFilePath(rawPath: String): String {
    return GitHubFilePath(rawPath).normalize()
}

internal fun isSensitiveGitHubPath(path: String): Boolean {
    return GitHubRepositoryPath(path).isSensitive()
}

internal fun requireGitHubFilePathAllowed(path: String) {
    GitHubRepositoryPath(path).requireAllowed()
}

private fun matchesGitHubPathPrefix(
    path: GitHubRepositoryPath,
    pathPrefix: GitHubPathPrefix
): Boolean {
    val prefix = pathPrefix.value
    if (prefix == null) return true
    if (path.value == prefix) return true
    return path.value.startsWith("$prefix/")
}

private class GitHubTreeEntry(private val item: JSONObject) {
    fun formattedPath(pathPrefix: GitHubPathPrefix): String? {
        if (item.optString("type") != "blob") return null
        val path = item.optString("path")
        if (path.isBlank()) return null
        if (!matchesGitHubPathPrefix(GitHubRepositoryPath(path), pathPrefix)) return null
        return path + sizeSuffix()
    }

    private fun sizeSuffix(): String {
        val size = item.optLong("size", -1L)
        if (size < 0) return ""
        return "  ($size bytes)"
    }
}

private fun gitHubTreePath(item: JSONObject?, pathPrefix: GitHubPathPrefix): String? {
    if (item == null) return null
    return GitHubTreeEntry(item).formattedPath(pathPrefix)
}

private fun gitHubTreePaths(tree: JSONArray, pathPrefix: GitHubPathPrefix): List<String> {
    val paths = mutableListOf<String>()
    for (index in 0 until tree.length()) {
        val path = gitHubTreePath(tree.optJSONObject(index), pathPrefix)
        if (path != null) paths.add(path)
    }
    return paths
}

internal fun gitHubTreePaths(tree: JSONArray, pathPrefix: String?): List<String> {
    return gitHubTreePaths(tree, GitHubPathPrefix(pathPrefix))
}

private fun validateGitHubFileMetadata(content: JSONObject) {
    val size = content.optLong("size", -1L)
    if (size > GITHUB_MAX_FILE_BYTES) throw IOException("File is larger than ${GITHUB_MAX_FILE_BYTES / 1024} KB")
    if (content.optString("type") != "file") throw IOException("The requested path is not a file")
    if (content.optString("encoding") != "base64") {
        throw IOException("GitHub did not return text content for this file")
    }
}

/** Base64 input owns the decoding failure and its public error message. */
private data class GitHubEncodedContent(val value: String) {
    fun decode(): ByteArray {
        return try {
            Base64.getDecoder().decode(value)
        } catch (e: Exception) {
            throw IOException("Could not decode file contents", e)
        }
    }
}

private fun decodeGitHubText(bytes: ByteArray): String {
    val text = bytes.toString(Charsets.UTF_8)
    val hasBinaryCharacter = text.any { character ->
        when (character) {
            '\n', '\r', '\t' -> false
            else -> character.code < 0x20
        }
    }
    if (hasBinaryCharacter) throw IOException("Binary files cannot be read as source text")
    return text
}

/** Validate and decode a GitHub contents response without changing its error order. */
internal fun decodeGitHubFileContent(content: JSONObject): String {
    validateGitHubFileMetadata(content)
    val encoded = content.optString("content").replace("\n", "").replace("\r", "")
    val bytes = GitHubEncodedContent(encoded).decode()
    if (bytes.size.toLong() > GITHUB_MAX_FILE_BYTES) {
        throw IOException("File is larger than ${GITHUB_MAX_FILE_BYTES / 1024} KB")
    }
    return decodeGitHubText(bytes)
}
