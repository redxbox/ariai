package com.ariai.app.data.remote

import java.net.URI
import java.net.URLDecoder

private val GITHUB_URL_REGEX = Regex(
    "https?://(?:www\\.)?github\\.com/[^\\s<>\\\"]+",
    RegexOption.IGNORE_CASE
)
private val OWNER_OR_REPO_REGEX = Regex("^[A-Za-z0-9_.-]{1,100}$")
private val SAFE_REF_CHARS_REGEX = Regex("^[A-Za-z0-9._/-]{1,200}$")

internal fun isGitHubRepositoryComponent(value: String): Boolean =
    OWNER_OR_REPO_REGEX.matches(value) && value != "." && value != ".."

private fun isSafeGitHubRefSegment(segment: String): Boolean =
    segment.isNotBlank() && segment != "." && segment != ".." && !segment.endsWith(".lock")

private fun hasUnsafeGitHubRefAffixes(value: String): Boolean =
    value.startsWith('/') || value.endsWith('/') || value.endsWith('.') ||
        value.contains("..") || value.contains("//")

internal fun isSafeGitHubRef(value: String): Boolean =
    SAFE_REF_CHARS_REGEX.matches(value) && !hasUnsafeGitHubRefAffixes(value) &&
        value.split('/').all(::isSafeGitHubRefSegment)

private fun decodeGitHubQueryComponent(value: String): String? =
    runCatching { URLDecoder.decode(value, Charsets.UTF_8.name()) }.getOrNull()

private fun decodeGitHubPathSegment(value: String): String? =
    runCatching { URLDecoder.decode(value.replace("+", "%2B"), Charsets.UTF_8.name()) }.getOrNull()

private fun findGitHubUrl(text: String): String? =
    GITHUB_URL_REGEX.find(text)?.value
        ?.trimEnd('.', ',', ';', ')', ']', '،', '؛')
        ?.takeIf { it.length <= 2_048 }

private fun parseGitHubUri(raw: String): URI? =
    runCatching { URI(raw) }.getOrNull()

private fun parseGitHubUserUri(text: String): URI? {
    val raw = findGitHubUrl(text) ?: return null
    val uri = parseGitHubUri(raw) ?: return null
    return uri.takeIf(::isGitHubUri)
}

private fun isGitHubUri(uri: URI): Boolean {
    val host = uri.host?.lowercase()
    return uri.userInfo == null && (host == "github.com" || host == "www.github.com")
}

private fun gitHubRepositoryParts(uri: URI): Pair<String, String>? {
    val parts = uri.path.trim('/').split('/').filter { it.isNotBlank() }
    if (parts.size < 2) return null
    return parts[0] to parts[1].removeSuffix(".git")
}

private fun validGitHubRepositoryParts(uri: URI): Pair<String, String>? {
    val parts = gitHubRepositoryParts(uri) ?: return null
    return parts.takeIf {
        isGitHubRepositoryComponent(it.first) && isGitHubRepositoryComponent(it.second)
    }
}

private fun gitHubRefParameter(parameter: String): String? {
    val key = decodeGitHubQueryComponent(parameter.substringBefore('=')) ?: return null
    if (!key.equals("ref", ignoreCase = true)) return null
    return decodeGitHubQueryComponent(parameter.substringAfter('=', missingDelimiterValue = ""))
}

private fun hasInvalidGitHubRefQuery(parameters: List<String>, refParams: List<String>): Boolean {
    val hasRefKey = parameters.any { parameter ->
        (decodeGitHubQueryComponent(parameter.substringBefore('=')) ?: "")
            .equals("ref", ignoreCase = true)
    }
    return hasRefKey && (refParams.size != 1 || !isSafeGitHubRef(refParams.single()))
}

private fun isGitHubRefPath(kind: String?): Boolean =
    kind?.let { value ->
        value.equals("tree", ignoreCase = true) ||
            value.equals("blob", ignoreCase = true) ||
            value.equals("commit", ignoreCase = true)
    } == true

private fun gitHubPathRef(uri: URI): String? {
    val rawParts = uri.rawPath.orEmpty().trim('/').split('/').filter { it.isNotBlank() }
    val isRefPath = isGitHubRefPath(rawParts.getOrNull(2))
    val rawPathRef = rawParts.getOrNull(3).takeIf { rawParts.size >= 4 && isRefPath }
    return rawPathRef?.let(::decodeGitHubPathSegment)
}

private sealed interface GitHubRefParseResult {
    data class Valid(val ref: String?) : GitHubRefParseResult
    object Invalid : GitHubRefParseResult
}

private fun parseGitHubRef(uri: URI): GitHubRefParseResult {
    val queryParameters = uri.rawQuery.orEmpty().split('&')
    val refParams = queryParameters.mapNotNull(::gitHubRefParameter)
    if (hasInvalidGitHubRefQuery(queryParameters, refParams)) return GitHubRefParseResult.Invalid

    // A slash in a branch name must be percent-encoded here (or supplied as ?ref=...),
    // since an unescaped slash is indistinguishable from a repository subpath.
    val pathRef = gitHubPathRef(uri)
    val ref = refParams.singleOrNull() ?: pathRef
    if (ref != null && !isSafeGitHubRef(ref)) return GitHubRefParseResult.Invalid
    return GitHubRefParseResult.Valid(ref)
}

/** Parse the same explicitly supplied GitHub URL forms as the repository client. */
internal fun parseGitHubRepository(text: String): GitHubRepositoryClient.Repository? {
    val uri = parseGitHubUserUri(text) ?: return null
    val (owner, name) = validGitHubRepositoryParts(uri) ?: return null
    return when (val parsedRef = parseGitHubRef(uri)) {
        is GitHubRefParseResult.Valid -> GitHubRepositoryClient.Repository(owner, name, parsedRef.ref)
        GitHubRefParseResult.Invalid -> null
    }
}
