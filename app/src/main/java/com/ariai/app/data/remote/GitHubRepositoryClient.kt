package com.ariai.app.data.remote

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Reject a successful but malformed tree response rather than reporting an empty repository. */
internal fun requireGitHubTreeArray(response: JSONObject): JSONArray =
    response.optJSONArray("tree") ?: throw IOException("GitHub returned an invalid repository tree response")

/** Read-only access to public repositories, bound to a GitHub URL explicitly supplied by the user. */
class GitHubRepositoryClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()
    private val branchCache = ConcurrentHashMap<String, String>()

    data class Repository(val owner: String, val name: String, val ref: String? = null) {
        init {
            require(isGitHubRepositoryComponent(owner) && isGitHubRepositoryComponent(name)) { "Invalid GitHub repository identity" }
            require(ref == null || isSafeGitHubRef(ref)) { "Invalid GitHub reference" }
        }

        val key: String get() = "$owner/$name"
        val cacheKey: String get() = "$key@${ref.orEmpty()}"

        companion object {
            fun fromUserText(text: String): Repository? = parseGitHubRepository(text)
        }
    }

    suspend fun listFiles(repository: Repository, rawPathPrefix: String? = null): String {
        val branch = resolveReference(repository)
        val encodedBranch = encodePathSegment(branch)
        val treeJson = getJson("https://api.github.com/repos/${repository.owner}/${repository.name}/git/trees/$encodedBranch?recursive=1")
        val tree = requireGitHubTreeArray(treeJson)
        val pathPrefix = normalizeGitHubFolderPath(rawPathPrefix)
        val paths = gitHubTreePaths(tree, pathPrefix)
        val cap = 200
        return buildString {
            appendLine("Public repository: ${repository.key}")
            appendLine(if (repository.ref == null) "Default branch: $branch" else "Requested ref: $branch")
            appendLine("Files in tree: ${paths.size}${if (treeJson.optBoolean("truncated")) " (GitHub truncated the tree)" else ""}")
            var displayed = 0
            for (path in paths.take(cap)) {
                if (length + path.length + 1 > MAX_TREE_CHARS) break
                appendLine(path)
                displayed++
            }
            if (paths.size > displayed) appendLine("[Showing $displayed paths only; call github_list_files with path_prefix for a narrower folder if needed.]")
        }
    }

    suspend fun readFile(repository: Repository, rawPath: String): String {
        val path = normalizeGitHubFilePath(rawPath)
        requireGitHubFilePathAllowed(path)

        val branch = resolveReference(repository)
        val encodedPath = path.split('/').joinToString("/") { encodePathSegment(it) }
        val encodedRef = URLEncoder.encode(branch, Charsets.UTF_8.name()).replace("+", "%20")
        val content = getJson("https://api.github.com/repos/${repository.owner}/${repository.name}/contents/$encodedPath?ref=$encodedRef")
        val text = decodeGitHubFileContent(content)
        return buildString {
            appendLine("Repository: ${repository.key} (branch $branch)")
            appendLine("File: $path")
            appendLine("---")
            append(text.take(MAX_FILE_CHARS))
            if (text.length > MAX_FILE_CHARS) append("\n[File truncated at $MAX_FILE_CHARS characters]")
        }
    }

    private suspend fun resolveReference(repository: Repository): String {
        repository.ref?.let { requested ->
            branchCache[repository.cacheKey] = requested
            return requested
        }
        branchCache[repository.cacheKey]?.takeIf { it.isNotBlank() }?.let { return it }
        val defaultBranch = getJson("https://api.github.com/repos/${repository.owner}/${repository.name}")
            .optString("default_branch").takeIf { it.isNotBlank() }
            ?: throw IOException("GitHub did not report a default branch")
        branchCache[repository.cacheKey] = defaultBranch
        return defaultBranch
    }

    private suspend fun getJson(url: String): JSONObject {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "AriAi-Android")
            .get()
            .build()
        return executeCancellable(request).use { response ->
            val body = readLimitedBody(response)
            if (!response.isSuccessful) {
                val detail = runCatching { JSONObject(body).optString("message") }.getOrDefault("")
                val status = when (response.code) {
                    403 -> "GitHub API rate limit reached; try again later."
                    404 -> "Repository or file not found, or it is private. Only public repositories are supported."
                    else -> "GitHub API request failed (HTTP ${response.code})${if (detail.isNotBlank()) ": $detail" else ""}"
                }
                throw IOException(status)
            }
            if (body.isBlank()) throw IOException("GitHub returned an empty response")
            JSONObject(body)
        }
    }

    private suspend fun executeCancellable(request: Request): Response = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: okhttp3.Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWith(Result.failure(e))
            }

            override fun onResponse(call: okhttp3.Call, response: Response) {
                if (continuation.isActive) continuation.resumeWith(Result.success(response)) else response.close()
            }
        })
    }

    private fun readLimitedBody(response: Response): String {
        val body = response.body ?: return ""
        if (body.contentLength() > MAX_RESPONSE_BYTES.toLong()) throw IOException("GitHub response exceeds the size limit")
        val output = ByteArrayOutputStream()
        body.byteStream().use { input ->
            val buffer = ByteArray(8_192)
            while (output.size() <= MAX_RESPONSE_BYTES) {
                val count = input.read(buffer, 0, minOf(buffer.size, MAX_RESPONSE_BYTES + 1 - output.size()))
                if (count < 0) break
                output.write(buffer, 0, count)
            }
        }
        if (output.size() > MAX_RESPONSE_BYTES) throw IOException("GitHub response exceeds the size limit")
        return output.toByteArray().toString(Charsets.UTF_8)
    }

    private fun encodePathSegment(segment: String): String =
        URLEncoder.encode(segment, Charsets.UTF_8.name()).replace("+", "%20")

    private companion object {
        const val MAX_FILE_CHARS = 8_000
        const val MAX_TREE_CHARS = 4_000
        const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024
    }
}
