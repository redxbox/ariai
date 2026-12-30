package com.ariai.app.data.remote

import java.net.URI
import java.net.URLDecoder

private val GITHUB_URL_REGEX = Regex(
    "https?://(?:www\\.)?github\\.com/[^\\s<>\\\"]+",
    RegexOption.IGNORE_CASE
)
private val OWNER_OR_REPO_REGEX = Regex("^[A-Za-z0-9_.-]{1,100}$")
private val SAFE_REF_CHARS_REGEX = Regex("^[A-Za-z0-9._/-]{1,200}$")
private val GITHUB_HOSTS = setOf("github.com", "www.github.com")
private val GITHUB_REF_PATH_KINDS = setOf("tree", "blob", "commit")

/** A repository name component with the validation rules used by the client. */
private data class GitHubRepositoryComponent(val value: String) {
    fun isValid(): Boolean {
        if (!OWNER_OR_REPO_REGEX.matches(value)) return false
        if (value == ".") return false
        return value != ".."
    }
}

/** A Git ref together with its path-segment and affix validation. */
private data class GitHubRepositoryRef(val value: String) {
    fun isValid(): Boolean {
        if (!SAFE_REF_CHARS_REGEX.matches(value)) return false
        if (hasUnsafeAffixes()) return false
        return segments().all { segment -> segment.isValid() }
    }

    private fun hasUnsafeAffixes(): Boolean {
        if (value.startsWith('/')) return true
        if (value.endsWith('/')) return true
        if (value.endsWith('.')) return true
        if (value.contains("..")) return true
        return value.contains("//")
    }

    private fun segments(): List<GitHubRefSegment> {
        return value.split('/').map(::GitHubRefSegment)
    }
}

private data class GitHubRefSegment(val value: String) {
    fun isValid(): Boolean {
        if (value.isBlank()) return false
        if (value == ".") return false
        if (value == "..") return false
        return !value.endsWith(".lock")
    }
}

private data class GitHubRepositoryText(val value: String)

/** An encoded URL component; query and path decoding intentionally differ for '+'. */
private data class GitHubEncodedComponent(val value: String) {
    fun decodeQuery(): String? {
        return runCatching {
            URLDecoder.decode(value, Charsets.UTF_8.name())
        }.getOrNull()
    }

    fun decodePath(): String? {
        return runCatching {
            URLDecoder.decode(value.replace("+", "%2B"), Charsets.UTF_8.name())
        }.getOrNull()
    }
}

private data class GitHubQueryParameter(val value: String) {
    fun key(): GitHubEncodedComponent {
        return GitHubEncodedComponent(value.substringBefore('='))
    }

    fun value(): GitHubEncodedComponent {
        return GitHubEncodedComponent(value.substringAfter('=', missingDelimiterValue = ""))
    }
}

internal fun isGitHubRepositoryComponent(value: String): Boolean {
    return GitHubRepositoryComponent(value).isValid()
}

internal fun isSafeGitHubRef(value: String): Boolean {
    return GitHubRepositoryRef(value).isValid()
}

private fun findGitHubUrl(input: GitHubRepositoryText): GitHubEncodedComponent? {
    val raw = GITHUB_URL_REGEX.find(input.value)?.value
        ?.trimEnd('.', ',', ';', ')', ']', '،', '؛')
        ?.takeIf { it.length <= 2_048 }
        ?: return null
    return GitHubEncodedComponent(raw)
}

private fun parseGitHubUri(raw: GitHubEncodedComponent): URI? {
    return runCatching { URI(raw.value) }.getOrNull()
}

private fun isGitHubUri(uri: URI): Boolean {
    if (uri.userInfo != null) return false
    val host = uri.host?.lowercase()
    return host in GITHUB_HOSTS
}

private fun parseGitHubUserUri(input: GitHubRepositoryText): URI? {
    val raw = findGitHubUrl(input) ?: return null
    val uri = parseGitHubUri(raw) ?: return null
    if (!isGitHubUri(uri)) return null
    return uri
}

private fun gitHubRepositoryParts(uri: URI): Pair<String, String>? {
    val parts = uri.path.trim('/').split('/').filter { it.isNotBlank() }
    if (parts.size < 2) return null
    return parts[0] to parts[1].removeSuffix(".git")
}

private fun validGitHubRepositoryParts(uri: URI): Pair<String, String>? {
    val parts = gitHubRepositoryParts(uri) ?: return null
    if (!GitHubRepositoryComponent(parts.first).isValid()) return null
    if (!GitHubRepositoryComponent(parts.second).isValid()) return null
    return parts
}

private fun gitHubRefParameter(parameter: GitHubQueryParameter): GitHubRepositoryRef? {
    val key = parameter.key().decodeQuery() ?: return null
    if (!key.equals("ref", ignoreCase = true)) return null
    val value = parameter.value().decodeQuery() ?: return null
    return GitHubRepositoryRef(value)
}

private fun isGitHubRefKey(parameter: GitHubQueryParameter): Boolean {
    val key = parameter.key().decodeQuery() ?: return false
    return key.equals("ref", ignoreCase = true)
}

private fun gitHubQueryParameters(uri: URI): List<GitHubQueryParameter> {
    return uri.rawQuery.orEmpty().split('&').map(::GitHubQueryParameter)
}

private fun hasInvalidGitHubRefQuery(
    parameters: List<GitHubQueryParameter>,
    refParams: List<GitHubRepositoryRef>
): Boolean {
    if (!parameters.any(::isGitHubRefKey)) return false
    if (refParams.size != 1) return true
    return !refParams.single().isValid()
}

private fun isGitHubRefPath(kind: GitHubEncodedComponent?): Boolean {
    val value = kind?.value ?: return false
    return GITHUB_REF_PATH_KINDS.any { candidate ->
        value.equals(candidate, ignoreCase = true)
    }
}

private fun gitHubPathRef(uri: URI): GitHubRepositoryRef? {
    val rawParts = uri.rawPath.orEmpty().trim('/').split('/')
        .filter { it.isNotBlank() }
        .map(::GitHubEncodedComponent)
    if (rawParts.size < 4) return null
    if (!isGitHubRefPath(rawParts[2])) return null
    val decoded = rawParts[3].decodePath() ?: return null
    return GitHubRepositoryRef(decoded)
}

private sealed interface GitHubRefParseResult {
    data class Valid(val ref: GitHubRepositoryRef?) : GitHubRefParseResult
    object Invalid : GitHubRefParseResult
}

private fun parseGitHubRef(uri: URI): GitHubRefParseResult {
    val queryParameters = gitHubQueryParameters(uri)
    val refParams = queryParameters.mapNotNull(::gitHubRefParameter)
    if (hasInvalidGitHubRefQuery(queryParameters, refParams)) {
        return GitHubRefParseResult.Invalid
    }

    // A slash in a branch name must be percent-encoded here (or supplied as ?ref=...),
    // since an unescaped slash is indistinguishable from a repository subpath.
    val pathRef = gitHubPathRef(uri)
    val ref = refParams.singleOrNull() ?: pathRef
    if (ref != null) {
        if (!ref.isValid()) return GitHubRefParseResult.Invalid
    }
    return GitHubRefParseResult.Valid(ref)
}

private fun parseGitHubRepositoryInput(input: GitHubRepositoryText): GitHubRepositoryClient.Repository? {
    val uri = parseGitHubUserUri(input) ?: return null
    val (owner, name) = validGitHubRepositoryParts(uri) ?: return null
    return when (val parsedRef = parseGitHubRef(uri)) {
        is GitHubRefParseResult.Valid ->
            GitHubRepositoryClient.Repository(owner, name, parsedRef.ref?.value)
        GitHubRefParseResult.Invalid -> null
    }
}

/** Parse the same explicitly supplied GitHub URL forms as the repository client. */
internal fun parseGitHubRepository(text: String): GitHubRepositoryClient.Repository? {
    return parseGitHubRepositoryInput(GitHubRepositoryText(text))
}
