package com.ariai.app.data.remote

import com.ariai.app.data.models.*
import com.ariai.app.data.serialization.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.KSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.*
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONArray
import com.ariai.app.util.tx
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

private val RESPONSES_TOOLS_UNSUPPORTED =
    "Response API mode cannot run custom tools yet. Turn it off for this model in its settings."

class AIClient(
    private val oauthSessionManager: OAuthSessionManager? = null
) {
    private val publicUrlFetcher = PublicUrlFetcher()
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        // Long-silence tolerance: reasoning models and agent steps can pause between
        // tokens for minutes; a 2-minute gap cut replies off mid-answer.
        .readTimeout(300, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .addNetworkInterceptor(clientIdentityInterceptor)
        .build()

    /** Applies provider auth, then custom headers so explicitly configured headers can override defaults. */
    private suspend fun Request.Builder.addProviderHeaders(provider: Provider, modelId: String? = null): Request.Builder {
        if (provider.providerConfigNeedsReentry) {
            throw IOException(
                "${tx("Saved provider settings could not be unlocked.")} " +
                    tx("Re-enter the provider configuration in AI Providers and save.")
            )
        }
        if (provider.authType == ProviderAuthType.API_KEY && provider.apiKeyNeedsReentry &&
            provider.apiKey.isBlank() && provider.type != ProviderType.OLLAMA
        ) {
            throw IOException("${tx("The saved API key could not be unlocked.")} ${tx("Re-enter it in AI Providers and save.")}")
        }
        if (provider.authType == ProviderAuthType.OAUTH2 && provider.oauthStateNeedsReentry) {
            throw IOException(tx("Reconnect this provider; its saved OAuth state could not be unlocked."))
        }
        val key = when (provider.authType) {
            ProviderAuthType.API_KEY -> provider.apiKey.trim()
            ProviderAuthType.OAUTH2 -> (oauthSessionManager
                ?: throw IOException(tx("OAuth is unavailable. Restart AriAi and try again.")))
                .providerAccessToken(provider)
        }
        if (provider.authType == ProviderAuthType.OAUTH2) {
            header("Authorization", "Bearer $key")
        } else when (provider.type) {
            ProviderType.GEMINI -> if (key.isNotBlank()) header("x-goog-api-key", key)
            ProviderType.ANTHROPIC -> {
                if (key.isNotBlank()) header("x-api-key", key)
                header("anthropic-version", "2023-06-01")
            }
            else -> if (key.isNotBlank()) header("Authorization", "Bearer $key")
        }
        val modelHeaders = provider.models.find { it.id == modelId }?.headers.orEmpty()
        (provider.customHeaders + modelHeaders).forEach { (name, value) ->
            if (name.isNotBlank() && value.isNotBlank()) header(name, value)
        }
        return this
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun chatCompletionStream(
        provider: Provider,
        messages: List<ChatMessage>,
        modelId: String,
        systemPrompt: String? = null,
        temperature: Float = 0.7f,
        topP: Float = 1.0f,
        searchContext: String? = null,
        reasoning: ReasoningLevel = ReasoningLevel.AUTO,
        nativeSearch: Boolean = false,
        stream: Boolean = true,
        allowUrlContext: Boolean = true,
        onUsage: (TokenUsage) -> Unit = {}
    ): Flow<String> {
        if (isResponsesMode(provider, modelId)) {
            return responsesTextFlow(provider, messages, modelId, systemPrompt, temperature, topP, reasoning, stream)
        }
        val reportedUsage = AtomicReference<TokenUsage?>(null)
        val reportUsage: (JSONObject) -> Unit = { json ->
            parseTokenUsage(json, provider.type)?.let { update ->
                val snapshot = reportedUsage.updateAndGet { current -> mergeTokenUsage(current, update) } ?: update
                runCatching { onUsage(snapshot) }
                    .onFailure { com.ariai.app.util.AppLog.warn(it, "report token usage") }
            }
        }
        return if (stream) callbackFlow {
            val producer = this
            val url = buildChatUrl(provider, modelId)
            val preparedMessages = prepareMessagesForModel(provider, modelId, messages)
            val body = buildRequestBody(
                provider = provider,
                messages = preparedMessages,
                modelId = modelId,
                systemPrompt = systemPrompt,
                temperature = temperature,
                topP = topP,
                searchContext = searchContext,
                isStream = true,
                reasoning = reasoning,
                nativeSearch = nativeSearch,
                allowUrlContext = allowUrlContext
            )
            val request = Request.Builder()
                .url(url)
                .post(body)
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream, application/json")
                .addProviderHeaders(provider, modelId)
                .build()

            val eventSource = EventSources.createFactory(client).newEventSource(
                request,
                object : EventSourceListener() {
                    override fun onOpen(eventSource: EventSource, response: Response) {
                        if (!response.isSuccessful) {
                            producer.close(IOException("API Error ${response.code}: ${response.message}"))
                            eventSource.cancel()
                        }
                    }

                    override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                        if (data.trim() == "[DONE]") {
                            producer.close()
                            eventSource.cancel()
                            return
                        }
                        try {
                            val json = JSONObject(data)
                            if (json.optString("type") == "error" || json.has("error")) {
                                val error = json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                                    ?: json.optString("error", "Provider returned an error")
                                producer.close(IOException(error))
                                eventSource.cancel()
                                return
                            }
                            reportUsage(json)
                            if (hasUnexecutedToolCalls(json, provider.type)) {
                                producer.close(IOException("The provider requested a tool call that AriAi cannot execute yet. Disable custom tools or use built-in search."))
                                eventSource.cancel()
                                return
                            }
                            val text = if (provider.type == ProviderType.GEMINI) {
                                parseGeminiResponse(json)
                            } else {
                                parseOpenAIStreamChunk(json)
                            }
                            if (text.isNotEmpty()) {
                                val result = producer.trySend(text)
                                if (result.isFailure) eventSource.cancel()
                            }
                        } catch (e: Exception) {
                            // Ignore non-JSON keep-alive events; real provider errors are handled above.
                            com.ariai.app.util.AppLog.warn(e, "SSE event parse")
                        }
                    }

                    override fun onClosed(eventSource: EventSource) {
                        producer.close()
                    }

                    override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                        val responseError = runCatching {
                            response?.body?.readUtf8AtMost(HttpBodyLimits.ERROR_BYTES)?.take(500).orEmpty()
                        }.getOrDefault("")
                        val message = when {
                            response != null && !response.isSuccessful -> "API Error ${response.code}: ${responseError.ifBlank { response.message }}"
                            !responseError.isBlank() -> responseError
                            else -> t?.message ?: "Streaming request failed"
                        }
                        response?.close()
                        eventSource.cancel()
                        producer.close(IOException(message, t))
                    }
                }
            )

            awaitClose { eventSource.cancel() }
        } else flow {
            emit(requestNonStreaming(
                provider, messages, modelId, systemPrompt, temperature, topP, searchContext,
                reasoning, nativeSearch, allowUrlContext, reportUsage
            ))
        }
    }

    private suspend fun requestNonStreaming(
        provider: Provider,
        messages: List<ChatMessage>,
        modelId: String,
        systemPrompt: String?,
        temperature: Float,
        topP: Float,
        searchContext: String?,
        reasoning: ReasoningLevel,
        nativeSearch: Boolean,
        allowUrlContext: Boolean,
        reportUsage: (JSONObject) -> Unit
    ): String {
        val preparedMessages = prepareMessagesForModel(provider, modelId, messages)
        val request = Request.Builder()
            .url(buildChatUrl(provider, modelId, forceNonStream = true))
            .post(buildRequestBody(
                provider = provider,
                messages = preparedMessages,
                modelId = modelId,
                systemPrompt = systemPrompt,
                temperature = temperature,
                topP = topP,
                searchContext = searchContext,
                isStream = false,
                reasoning = reasoning,
                nativeSearch = nativeSearch,
                allowUrlContext = allowUrlContext
            ))
            .header("Content-Type", "application/json")
            .addProviderHeaders(provider, modelId)
            .build()

        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWith(Result.failure(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use { received ->
                            val raw = received.body?.readUtf8AtMost(HttpBodyLimits.JSON_BYTES).orEmpty()
                            if (!received.isSuccessful) {
                                throw IOException("API Error ${received.code}: ${raw.ifBlank { received.message }.take(500)}")
                            }
                            if (raw.isBlank()) throw IOException("Empty response from API")
                            val json = JSONObject(raw)
                            reportUsage(json)
                            if (json.has("error")) {
                                val error = json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                                    ?: json.optString("error", "Provider returned an error")
                                throw IOException(error)
                            }
                            if (hasUnexecutedToolCalls(json, provider.type)) {
                                throw IOException("The provider requested a tool call that AriAi cannot execute yet. Disable custom tools or use built-in search.")
                            }
                            val text = when (provider.type) {
                                ProviderType.GEMINI -> parseGeminiResponse(json)
                                ProviderType.ANTHROPIC -> parseAnthropicResponse(json)
                                else -> parseOpenAINonStreaming(json)
                            }
                            if (text.isBlank()) throw IOException("The provider returned no text response")
                            text
                        }
                    }
                    if (continuation.isActive) continuation.resumeWith(result)
                }
            })
        }
    }

    /** Requests one non-streaming model step with executable function tools attached. */
    suspend fun chatCompletionStep(
        provider: Provider,
        messages: List<ChatMessage>,
        modelId: String,
        systemPrompt: String?,
        tools: List<ChatFunctionTool>,
        temperature: Float = 0.7f,
        topP: Float = 1.0f,
        searchContext: String? = null,
        reasoning: ReasoningLevel = ReasoningLevel.AUTO,
        nativeSearch: Boolean = false,
        allowUrlContext: Boolean = true
    ): AgentStep {
        if (isResponsesMode(provider, modelId)) {
            if (tools.isNotEmpty()) throw IOException(RESPONSES_TOOLS_UNSUPPORTED)
            val text = responsesNonStreaming(provider, messages, modelId, systemPrompt, temperature, topP, reasoning)
            return AgentStep(text = text, toolCalls = emptyList())
        }
        val preparedMessages = prepareMessagesForModel(provider, modelId, messages)
        val request = Request.Builder()
            .url(buildChatUrl(provider, modelId, forceNonStream = true))
            .post(buildRequestBody(
                provider = provider,
                messages = preparedMessages,
                modelId = modelId,
                systemPrompt = systemPrompt,
                temperature = temperature,
                topP = topP,
                searchContext = searchContext,
                isStream = false,
                reasoning = reasoning,
                nativeSearch = nativeSearch,
                functionTools = tools,
                allowUrlContext = allowUrlContext
            ))
            .header("Content-Type", "application/json")
            .addProviderHeaders(provider, modelId)
            .build()

        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWith(Result.failure(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use { received ->
                            val raw = received.body?.readUtf8AtMost(HttpBodyLimits.JSON_BYTES).orEmpty()
                            if (!received.isSuccessful) {
                                throw IOException("API Error ${received.code}: ${raw.ifBlank { received.message }.take(500)}")
                            }
                            if (raw.isBlank()) throw IOException("Empty response from API")
                            val json = JSONObject(raw)
                            if (json.has("error")) {
                                val error = json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                                    ?: json.optString("error", "Provider returned an error")
                                throw IOException(error)
                            }
                            val step = parseAgentStep(json, provider.type)
                            if (step.text.isBlank() && step.toolCalls.isEmpty()) {
                                throw IOException("The provider returned neither a reply nor a tool call")
                            }
                            step
                        }
                    }
                    if (continuation.isActive) continuation.resumeWith(result)
                }
            })
        }
    }

    /** Streams a tool-enabled step for OpenAI-compatible, Anthropic, and Gemini endpoints. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    internal fun chatCompletionStepStream(
        provider: Provider,
        messages: List<ChatMessage>,
        modelId: String,
        systemPrompt: String?,
        tools: List<ChatFunctionTool>,
        temperature: Float = 0.7f,
        topP: Float = 1.0f,
        searchContext: String? = null,
        reasoning: ReasoningLevel = ReasoningLevel.AUTO,
        nativeSearch: Boolean = false,
        stream: Boolean = true,
        allowUrlContext: Boolean = true,
        onUsage: (TokenUsage) -> Unit = {}
    ): Flow<AgentStepStreamEvent> {
        if (isResponsesMode(provider, modelId)) {
            if (tools.isNotEmpty()) return flow<AgentStepStreamEvent> { throw IOException(RESPONSES_TOOLS_UNSUPPORTED) }
            return flow<AgentStepStreamEvent> {
                val text = StringBuilder()
                responsesTextFlow(provider, messages, modelId, systemPrompt, temperature, topP, reasoning, stream)
                    .collect { delta ->
                        text.append(delta)
                        emit(AgentStepStreamEvent.TextDelta(delta))
                    }
                emit(AgentStepStreamEvent.Completed(AgentStep(text.toString(), emptyList())))
            }
        }
        if (!stream) return flow {
            val step = chatCompletionStep(
                provider, messages, modelId, systemPrompt, tools, temperature, topP,
                searchContext, reasoning, nativeSearch, allowUrlContext
            )
            step.usage?.let { usage -> runCatching { onUsage(usage) } }
            emit(AgentStepStreamEvent.Completed(step))
        }

        return callbackFlow {
            val producer = this
            val accumulator = AgentStepStreamAccumulator(provider.type)
            val finished = java.util.concurrent.atomic.AtomicBoolean(false)
            val lastReportedUsage = AtomicReference<TokenUsage?>(null)
            val preparedMessages = prepareMessagesForModel(provider, modelId, messages)
            val request = Request.Builder()
                .url(buildChatUrl(provider, modelId))
                .post(buildRequestBody(
                    provider = provider,
                    messages = preparedMessages,
                    modelId = modelId,
                    systemPrompt = systemPrompt,
                    temperature = temperature,
                    topP = topP,
                    searchContext = searchContext,
                    isStream = true,
                    reasoning = reasoning,
                    nativeSearch = nativeSearch,
                    functionTools = tools,
                    allowUrlContext = allowUrlContext
                ))
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream, application/json")
                .addProviderHeaders(provider, modelId)
                .build()

            fun reportUsage() {
                val usage = accumulator.usage ?: return
                if (lastReportedUsage.getAndSet(usage) != usage) {
                    runCatching { onUsage(usage) }
                        .onFailure { com.ariai.app.util.AppLog.warn(it, "report streamed tool usage") }
                }
            }

            fun complete() {
                if (!finished.compareAndSet(false, true)) return
                reportUsage()
                producer.trySend(AgentStepStreamEvent.Completed(accumulator.finish()))
                producer.close()
            }

            fun fail(error: IOException) {
                if (!finished.compareAndSet(false, true)) return
                producer.close(error)
            }

            val eventSource = EventSources.createFactory(client).newEventSource(
                request,
                object : EventSourceListener() {
                    override fun onOpen(eventSource: EventSource, response: Response) {
                        if (response.isSuccessful) return
                        val body = runCatching {
                            response.body?.readUtf8AtMost(HttpBodyLimits.ERROR_BYTES).orEmpty()
                        }.getOrDefault("")
                        val message = "API Error ${response.code}: ${body.ifBlank { response.message }.take(500)}"
                        val unsupported = isUnsupportedStreamingResponse(response.code, body)
                        if (unsupported) fail(StreamingNotSupportedException(message)) else fail(IOException(message))
                        eventSource.cancel()
                    }

                    override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                        if (data.trim() == "[DONE]") {
                            complete()
                            eventSource.cancel()
                            return
                        }
                        if (data.isBlank()) return
                        try {
                            val json = JSONObject(data)
                            if (type == "error" || json.optString("type") == "error" || json.has("error")) {
                                val detail = json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                                    ?: json.optString("message").takeIf { it.isNotBlank() }
                                    ?: json.optString("error", "Provider returned an error")
                                fail(IOException(detail.take(500)))
                                eventSource.cancel()
                                return
                            }
                            val text = accumulator.consume(json, type)
                            reportUsage()
                            if (text.isNotEmpty()) {
                                val result = producer.trySend(AgentStepStreamEvent.TextDelta(text))
                                if (result.isFailure) eventSource.cancel()
                            }
                            if (provider.type == ProviderType.ANTHROPIC &&
                                (type == "message_stop" || json.optString("type") == "message_stop")) {
                                complete()
                                eventSource.cancel()
                            }
                        } catch (error: Exception) {
                            if (error is IOException) {
                                fail(error)
                                eventSource.cancel()
                            } else {
                                com.ariai.app.util.AppLog.warn(error, "tool SSE event parse")
                            }
                        }
                    }

                    override fun onClosed(eventSource: EventSource) {
                        complete()
                    }

                    override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                        val responseBody = runCatching {
                            response?.body?.readUtf8AtMost(HttpBodyLimits.ERROR_BYTES).orEmpty()
                        }.getOrDefault("")
                        val error = if (response != null && !response.isSuccessful) {
                            val message = "API Error ${response.code}: ${responseBody.ifBlank { response.message }.take(500)}"
                            if (isUnsupportedStreamingResponse(response.code, responseBody)) {
                                StreamingNotSupportedException(message, t)
                            } else IOException(message, t)
                        } else {
                            IOException(responseBody.takeIf { it.isNotBlank() } ?: t?.message ?: "Streaming request failed", t)
                        }
                        response?.close()
                        if (!finished.compareAndSet(false, true)) return
                        producer.close(error)
                    }
                }
            )

            awaitClose { eventSource.cancel() }
        }
    }

    internal fun isUnsupportedStreamingResponse(statusCode: Int, body: String): Boolean {
        if (statusCode in setOf(404, 405, 406, 415, 501)) return true
        if (statusCode != 400) return false
        val detail = body.lowercase()
        return "stream" in detail || "sse" in detail || "event-stream" in detail
    }

    suspend fun generateImage(
        provider: Provider,
        request: ImageGenRequest
    ): ImageGenResponse = withContext(Dispatchers.IO) {
        if (provider.type == ProviderType.GEMINI) {
            return@withContext generateGeminiImage(provider, request)
        }

        val url = "${provider.baseUrl.trimEnd('/')}/images/generations"
        val jsonBody = providerRequestBody(
            OpenAiImageGenerationRequest(
                model = request.model,
                prompt = request.prompt,
                n = request.n.coerceIn(1, 4),
                size = request.size,
                quality = request.quality.takeIf { it.isNotBlank() },
                style = request.style
            ),
            OpenAiImageGenerationRequest.serializer()
        )
        val httpRequest = Request.Builder()
            .url(url)
            .post(jsonBody)
            .addProviderHeaders(provider, request.model)
            .build()

        client.executeCancellable(httpRequest).use { response ->
            val raw = response.body?.readUtf8AtMost(HttpBodyLimits.IMAGE_JSON_BYTES).orEmpty()
            if (!response.isSuccessful) {
                // Some OpenAI-compatible gateways return image output through chat completions.
                if (response.code in listOf(400, 404, 405, 422) && provider.type != ProviderType.ANTHROPIC) {
                    return@withContext generateImageViaChat(provider, request)
                }
                throw IOException("Image generation failed: HTTP ${response.code}: ${raw.take(500)}")
            }
            val dataArray = JSONObject(raw).optJSONArray("data") ?: JSONArray()
            val images = (0 until dataArray.length()).map { i ->
                val obj = dataArray.getJSONObject(i)
                GeneratedImage(
                    url = obj.optString("url").takeIf { it.isNotBlank() },
                    base64 = obj.optString("b64_json").takeIf { it.isNotBlank() },
                    revisedPrompt = obj.optString("revised_prompt").takeIf { it.isNotBlank() }
                )
            }
            ImageGenResponse(images, request.model)
        }
    }

    /** Imagen uses Google's predict endpoint, not the OpenAI /images/generations protocol. */
    private suspend fun generateGeminiImage(provider: Provider, request: ImageGenRequest): ImageGenResponse {
        val widthHeight = request.size.lowercase().split('x').mapNotNull { it.toIntOrNull() }
        val ratio = if (widthHeight.size == 2 && widthHeight[1] != 0) {
            val value = widthHeight[0].toDouble() / widthHeight[1]
            when {
                value > 1.2 -> "16:9"
                value < 0.83 -> "9:16"
                else -> "1:1"
            }
        } else "1:1"
        val body = providerRequestBody(
            ImagenPredictRequest(
                instances = listOf(ImagenInstance(prompt = request.prompt)),
                parameters = ImagenParameters(
                    sampleCount = request.n.coerceIn(1, 4),
                    aspectRatio = ratio
                )
            ),
            ImagenPredictRequest.serializer()
        )
        val url = "${provider.baseUrl.trimEnd('/')}/models/${request.model}:predict"
        val httpRequest = Request.Builder()
            .url(url)
            .post(body)
            .addProviderHeaders(provider, request.model)
            .build()
        return client.executeCancellable(httpRequest).use { response ->
            val raw = response.body?.readUtf8AtMost(HttpBodyLimits.IMAGE_JSON_BYTES).orEmpty()
            if (!response.isSuccessful) {
                throw IOException("Imagen request failed: HTTP ${response.code}: ${raw.take(500)}")
            }
            val predictions = JSONObject(raw).optJSONArray("predictions") ?: JSONArray()
            val images = (0 until predictions.length()).mapNotNull { i ->
                val prediction = predictions.optJSONObject(i) ?: return@mapNotNull null
                val encoded = prediction.optString("bytesBase64Encoded").takeIf { it.isNotBlank() }
                val imageUrl = prediction.optString("url").takeIf { it.isNotBlank() }
                if (encoded == null && imageUrl == null) return@mapNotNull null
                GeneratedImage(
                    url = imageUrl,
                    base64 = encoded,
                    revisedPrompt = prediction.optString("prompt").takeIf { it.isNotBlank() }
                )
            }
            ImageGenResponse(images, request.model)
        }
    }

    /** Edits an image with an instruction (OpenAI-compatible /images/edits). */
    suspend fun editImage(
        provider: Provider,
        model: String,
        image: java.io.File,
        prompt: String,
        mask: java.io.File? = null
    ): ImageGenResponse = withContext(Dispatchers.IO) {
        val url = "${provider.baseUrl.trimEnd('/')}/images/edits"
        val imageType = when (image.extension.lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            else -> "image/png"
        }
        require(image.isFile && image.length() <= MAX_IMAGE_EDIT_FILE_BYTES) { "The source image exceeds the supported edit size." }
        require(mask == null || (mask.isFile && mask.length() <= MAX_IMAGE_EDIT_FILE_BYTES)) { "The image mask exceeds the supported edit size." }
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", model)
            .addFormDataPart("prompt", prompt)
            .addFormDataPart("n", "1")
            .addFormDataPart("image", image.name, image.asRequestBody(imageType.toMediaType()))
        mask?.let { multipart.addFormDataPart("mask", it.name, it.asRequestBody("image/png".toMediaType())) }
        val body = multipart.build()
        val request = Request.Builder()
            .url(url)
            .post(body)
            .addProviderHeaders(provider, model)
            .build()
        client.executeCancellable(request).use { response ->
            val text = response.body?.readUtf8AtMost(HttpBodyLimits.IMAGE_JSON_BYTES).orEmpty()
            if (!response.isSuccessful) throw Exception("Image edit failed: HTTP ${response.code}")
            val data = JSONObject(text).optJSONArray("data") ?: JSONArray()
            val images = (0 until data.length()).map { i ->
                val obj = data.getJSONObject(i)
                GeneratedImage(
                    url = obj.optString("url", null),
                    base64 = obj.optString("b64_json", null),
                    revisedPrompt = obj.optString("revised_prompt", null)
                )
            }
            ImageGenResponse(images, model)
        }
    }

    private suspend fun generateImageViaChat(provider: Provider, request: ImageGenRequest): ImageGenResponse {
        val url = "${provider.baseUrl.trimEnd('/')}/chat/completions"
        val body = providerRequestBody(
            OpenAiChatRequest(
                model = request.model,
                messages = listOf(OpenAiChatMessage(role = "user", content = JsonPrimitive(request.prompt))),
                modalities = listOf("image", "text")
            ),
            OpenAiChatRequest.serializer()
        )
        val httpRequest = Request.Builder()
            .url(url)
            .post(body)
            .addProviderHeaders(provider, request.model)
            .build()
        return client.executeCancellable(httpRequest).use { response ->
            val text = response.body?.readUtf8AtMost(HttpBodyLimits.IMAGE_JSON_BYTES).orEmpty()
            if (!response.isSuccessful) throw Exception("Image gen failed: ${response.code}")
            val message = JSONObject(text).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            val images = message?.optJSONArray("images") ?: JSONArray()
            val out = (0 until images.length()).mapNotNull { i ->
                val u = images.optJSONObject(i)?.optJSONObject("image_url")?.optString("url", "").orEmpty()
                when {
                    u.isBlank() -> null
                    u.startsWith("data:") -> GeneratedImage(base64 = u.substringAfter("base64,"))
                    else -> GeneratedImage(url = u)
                }
            }
            if (out.isEmpty()) throw Exception("The model returned no image")
            ImageGenResponse(out, request.model)
        }
    }

    /** Returns the bytes of a generated image, from its base64 payload or its URL. */
    suspend fun imageBytes(image: GeneratedImage): ByteArray = withContext(Dispatchers.IO) {
        val b64 = image.base64
        if (!b64.isNullOrBlank()) return@withContext decodeGeneratedImageBase64(b64)
        val url = image.url ?: throw IOException("No image data returned")
        publicUrlFetcher.fetchImageBytes(url, maxBytes = HttpBodyLimits.IMAGE_BYTES)
    }

    /**
     * Lists the models the provider's API supports. Runs on the IO dispatcher, because
     * network calls on the main thread throw. Failures carry a readable message.
     */
    suspend fun listModels(provider: Provider): List<AIModel> = withContext(Dispatchers.IO) {
        val base = provider.baseUrl.trim().trimEnd('/')
        val url = when (provider.type) {
            ProviderType.GEMINI -> "$base/models"
            // Anthropic's models endpoint is /v1/models. The base URL may or may not already end in /v1.
            ProviderType.ANTHROPIC -> "${base.removeSuffix("/v1")}/v1/models"
            // OpenRouter lists only text models by default; ask for every output type.
            else -> if (base.contains("openrouter.ai")) "$base/models?output_modalities=all" else "$base/models"
        }

        val request = Request.Builder()
            .url(url)
            .get()
            .addProviderHeaders(provider)
            .build()

        val response = client.executeCancellable(request)
        response.use { r ->
            if (!r.isSuccessful) throw IllegalStateException("HTTP ${r.code} from ${url.substringBefore('?')}")
            val json = JSONObject(r.body?.readUtf8AtMost(HttpBodyLimits.JSON_BYTES) ?: throw IllegalStateException("Empty response"))
            val models = mutableListOf<AIModel>()

            if (provider.type == ProviderType.GEMINI) {
                val arr = json.optJSONArray("models") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val m = arr.getJSONObject(i)
                    val name = m.getString("name").removePrefix("models/")
                    // Gemini TTS uses a different API from chat; it is not offered as a chat model.
                    if (looksLikeAudioModel(name)) continue
                    // Image models are the ones that offer the "predict" method (Imagen), not by name.
                    val methods = m.optJSONArray("supportedGenerationMethods")
                    val methodNames = (0 until (methods?.length() ?: 0)).mapNotNull { methods?.optString(it) }.toSet()
                    // Method names come from the API: generateContent = chat/multimodal text, predict = Imagen,
                    // predictLongRunning = Veo. Name heuristics are only a fallback when the API omits them.
                    val imageGen = "predict" in methodNames
                    val videoGen = "predictLongRunning" in methodNames || (methodNames.isEmpty() && looksLikeVideoModel(name))
                    val chatModel = "generateContent" in methodNames && !looksLikeAudioModel(name)
                    if (videoGen) {
                        models.add(AIModel(name, name, provider.id, false, false, false, 0, supportsVideoGen = true, outputsText = false))
                    } else if (chatModel || imageGen) {
                        models.add(
                            AIModel(
                                id = name,
                                displayName = name,
                                providerId = provider.id,
                                supportsVision = chatModel,
                                supportsFunctionCalling = chatModel,
                                supportsImageGen = imageGen,
                                contextWindow = if (chatModel) 1000000 else 8192,
                                outputsText = chatModel,
                                supportsAudioInput = chatModel,
                                supportsVideoInput = chatModel
                            )
                        )
                    }
                }
            } else {
                val arr = json.optJSONArray("data") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val m = arr.getJSONObject(i)
                    val id = m.getString("id")
                    val arch = m.optJSONObject("architecture")
                    val inputs = modalityList(arch?.optJSONArray("input_modalities"))
                    val outputs = modalityList(arch?.optJSONArray("output_modalities") ?: m.optJSONArray("output_modalities"))
                    // Capabilities come from the model's own modality lists. Only when the endpoint
                    // publishes no modality data (plain OpenAI-style /models) do name guesses apply.
                    val hasMetadata = inputs.isNotEmpty() || outputs.isNotEmpty()
                    val videoOut = "video" in outputs || (!hasMetadata && looksLikeVideoModel(id))
                    val audioOut = ("audio" in outputs || (!hasMetadata && looksLikeAudioModel(id))) && "text" !in outputs
                    val visionIn = if (inputs.isNotEmpty()) "image" in inputs else id.contains("vision") || id.contains("4o")
                    models.add(
                        AIModel(
                            id = id,
                            displayName = id,
                            providerId = provider.id,
                            supportsVision = visionIn,
                            supportsFunctionCalling = true,
                            supportsImageGen = "image" in outputs,
                            contextWindow = 128000,
                            supportsVideoGen = videoOut,
                            supportsAudioGen = audioOut,
                            outputsText = (outputs.isEmpty() || "text" in outputs) && !videoOut && !audioOut,
                            supportsAudioInput = "audio" in inputs,
                            supportsVideoInput = "video" in inputs
                        )
                    )
                }
            }
            // OpenRouter lists video models on their own endpoint, not in /models.
            if (base.contains("openrouter.ai")) {
                models.addCatalog(catalogModels(provider, "$base/videos/models", listOf("video")))
                models.addCatalog(catalogModels(provider, "$base/models?output_modalities=speech", listOf("audio")))
            }
            if (base.contains("pollinations.ai")) {
                val origin = base.removeSuffix("/v1")
                models.addCatalog(catalogModels(provider, "$origin/video/models"))
                models.addCatalog(catalogModels(provider, "$origin/image/models"))
                models.addCatalog(catalogModels(provider, "$origin/audio/models", listOf("audio")))
            }
            if (models.isEmpty()) throw IllegalStateException("No models returned")
            models
        }
    }

    /**
     * Models from an extra catalog endpoint (OpenRouter /videos/models, Pollinations /video/models).
     * Type comes from output_modalities; [fixedOutputs] is used when the endpoint only lists one type.
     */
    private suspend fun catalogModels(provider: Provider, url: String, fixedOutputs: List<String>? = null): List<AIModel> {
        return try {
            val request = Request.Builder()
                .url(url)
                .get()
                .addProviderHeaders(provider)
                .build()
            client.executeCancellable(request).use { r ->
                if (!r.isSuccessful) return emptyList()
                val text = r.body?.readUtf8AtMost(HttpBodyLimits.JSON_BYTES) ?: return emptyList()
                val arr = if (text.trimStart().startsWith("[")) JSONArray(text)
                    else JSONObject(text).optJSONArray("data") ?: return emptyList()
                (0 until arr.length()).mapNotNull { i ->
                    val m = arr.optJSONObject(i) ?: return@mapNotNull null
                    val id = m.optString("id").ifBlank { m.optString("name") }.ifBlank { return@mapNotNull null }
                    val outputs = fixedOutputs ?: modalityList(m.optJSONArray("output_modalities"))
                    if (outputs.isEmpty()) return@mapNotNull null
                    AIModel(
                        id = id,
                        displayName = m.optString("title").ifBlank { m.optString("name").ifBlank { id } },
                        providerId = provider.id,
                        supportsVision = "image" in modalityList(m.optJSONArray("input_modalities")),
                        supportsFunctionCalling = false,
                        supportsImageGen = "image" in outputs,
                        contextWindow = 0,
                        supportsVideoGen = "video" in outputs,
                        supportsAudioGen = "audio" in outputs,
                        outputsText = "text" in outputs && "video" !in outputs && "audio" !in outputs
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            com.ariai.app.util.AppLog.warn(e, "AIClient.kt")
            emptyList()
        }
    }

    /** Adds catalog models, replacing any entry with the same id. */
    private fun MutableList<AIModel>.addCatalog(extra: List<AIModel>) {
        val ids = extra.map { it.id }.toSet()
        removeAll { it.id in ids }
        addAll(extra)
    }

    /** Built-in tool names enabled for this model. Only Gemini supports them. */
    private fun modelTools(provider: Provider, modelId: String): MutableList<String> {
        if (provider.type != ProviderType.GEMINI) return mutableListOf()
        val enabled = provider.models.find { it.id == modelId }?.builtInTools.orEmpty()
        return enabled.filter { it == "google_search" || it == "url_context" }.toMutableList()
    }

    internal fun buildChatUrl(provider: Provider, modelId: String = "", forceNonStream: Boolean = false): String {
        val base = provider.baseUrl.trimEnd('/')

        return when (provider.type) {
            ProviderType.GEMINI -> {
                val model = modelId.takeIf { it.isNotBlank() && !it.contains("/") }
                    ?: throw IllegalStateException("No Gemini model is selected")
                if (forceNonStream) {
                    "$base/models/$model:generateContent"
                } else {
                    "$base/models/$model:streamGenerateContent?alt=sse"
                }
            }
            ProviderType.ANTHROPIC -> "${base.removeSuffix("/v1")}/v1/messages"
            else -> {
                if (isResponsesMode(provider, modelId)) "$base/responses" else "$base/chat/completions"
            }
        }
    }

    private fun responsesTextFlow(
        provider: Provider,
        messages: List<ChatMessage>,
        modelId: String,
        systemPrompt: String?,
        temperature: Float,
        topP: Float,
        reasoning: ReasoningLevel,
        stream: Boolean
    ): Flow<String> {
        if (!stream) {
            return flow { emit(responsesNonStreaming(provider, messages, modelId, systemPrompt, temperature, topP, reasoning)) }
        }
        return callbackFlow {
            val body = buildResponsesBody(provider, messages, ResponsesRequestOptions(modelId, systemPrompt, temperature, topP, reasoning, stream = true))
            val request = Request.Builder()
                .url(buildChatUrl(provider, modelId))
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream, application/json")
                .addProviderHeaders(provider, modelId)
                .build()
            val eventSource = EventSources.createFactory(client).newEventSource(
                request,
                object : EventSourceListener() {
                    override fun onOpen(eventSource: EventSource, response: Response) {
                        if (!response.isSuccessful) {
                            close(IOException("API Error ${response.code}: ${response.message}"))
                            eventSource.cancel()
                        }
                    }

                    override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                        if (data.trim() == "[DONE]") {
                            close()
                            eventSource.cancel()
                            return
                        }
                        try {
                            val json = JSONObject(data)
                            if (json.optString("type") == "error" || json.has("error")) {
                                val error = json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                                    ?: "Provider returned an error"
                                close(IOException(error))
                                eventSource.cancel()
                                return
                            }
                            when (json.optString("type")) {
                                "response.output_text.delta" -> {
                                    val delta = json.optString("delta")
                                    if (delta.isNotEmpty() && trySend(delta).isFailure) eventSource.cancel()
                                }
                                "response.completed", "response.incomplete" -> {
                                    close()
                                    eventSource.cancel()
                                }
                            }
                        } catch (e: Exception) {
                            com.ariai.app.util.AppLog.warn(e, "Response API event parse")
                        }
                    }

                    override fun onClosed(eventSource: EventSource) {
                        close()
                    }

                    override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                        val responseError = runCatching {
                            response?.body?.readUtf8AtMost(HttpBodyLimits.ERROR_BYTES)?.take(500).orEmpty()
                        }.getOrDefault("")
                        val message = when {
                            response != null && !response.isSuccessful -> "API Error ${response.code}: ${responseError.ifBlank { response.message }}"
                            responseError.isNotBlank() -> responseError
                            else -> t?.message ?: "Streaming request failed"
                        }
                        response?.close()
                        eventSource.cancel()
                        close(IOException(message, t))
                    }
                }
            )
            awaitClose { eventSource.cancel() }
        }
    }

    private suspend fun responsesNonStreaming(
        provider: Provider,
        messages: List<ChatMessage>,
        modelId: String,
        systemPrompt: String?,
        temperature: Float,
        topP: Float,
        reasoning: ReasoningLevel
    ): String {
        val body = buildResponsesBody(provider, messages, ResponsesRequestOptions(modelId, systemPrompt, temperature, topP, reasoning, stream = false))
        val request = Request.Builder()
            .url(buildChatUrl(provider, modelId))
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Content-Type", "application/json")
            .addProviderHeaders(provider, modelId)
            .build()
        return withContext(Dispatchers.IO) {
            client.newCall(request).execute().use { received ->
                val raw = received.body?.readUtf8AtMost(HttpBodyLimits.JSON_BYTES).orEmpty()
                if (!received.isSuccessful) {
                    throw IOException("API Error ${received.code}: ${raw.ifBlank { received.message }.take(500)}")
                }
                if (raw.isBlank()) throw IOException("Empty response from API")
                val json = JSONObject(raw)
                val error = json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                if (error != null) throw IOException(error)
                parseResponsesText(json).ifBlank { throw IOException("The provider returned no text response") }
            }
        }
    }

    // Provider-specific request bodies, split out of buildRequestBody.
    private fun geminiRequestJson(
        provider: Provider,
        messages: List<ChatMessage>,
        modelId: String,
        systemPrompt: String?,
        temperature: Float,
        topP: Float,
        searchContext: String?,
        effectiveReasoning: ReasoningLevel,
        lastMessage: ChatMessage?,
        mediaInput: MediaInputSupport,
        nativeSearch: Boolean,
        functionTools: List<ChatFunctionTool>,
        allowUrlContext: Boolean
    ): JsonObject = run {
            val contents = messages.mapNotNull { message ->
                if (message.role == MessageRole.SYSTEM) return@mapNotNull null
                val parts = buildList {
                    if (message.role == MessageRole.TOOL) {
                        val response = buildJsonObject { put("result", message.content) }
                        add(
                            GeminiPart(
                                functionResponse = GeminiFunctionResponse(
                                    name = message.toolName.orEmpty(),
                                    response = response,
                                    id = message.toolCallId?.takeIf { it.isNotBlank() }
                                )
                            )
                        )
                    } else {
                        var text = message.promptText(
                            sendVideo = mediaInput.video,
                            sendAudio = { mediaInput.audio }
                        )
                        if (searchContext != null && message == lastMessage && message.role == MessageRole.USER) {
                            text = "Web search results:\n$searchContext\n\nUser question: $text\n\nAnswer using the search results when relevant."
                        }
                        if (text.isNotBlank()) add(GeminiPart(text = text))
                        message.imageParts().forEach { image ->
                            add(GeminiPart(inlineData = GeminiInlineData(image.mimeType, image.base64Data.orEmpty())))
                        }
                        if (mediaInput.video) {
                            message.videoParts().forEach { video ->
                                add(GeminiPart(inlineData = GeminiInlineData(video.mimeType, video.base64Data.orEmpty())))
                            }
                        }
                        if (mediaInput.audio) {
                            message.audioParts().forEach { audio ->
                                add(GeminiPart(inlineData = GeminiInlineData(audio.mimeType, audio.base64Data.orEmpty())))
                            }
                        }
                        message.toolCalls.forEach { call ->
                            add(
                                GeminiPart(
                                    functionCall = GeminiFunctionCall(
                                        name = call.name,
                                        args = call.arguments.asJsonObject(),
                                        id = call.id.takeIf { it.isNotBlank() }
                                    )
                                )
                            )
                        }
                    }
                }
                if (parts.isEmpty()) null
                else GeminiContent(
                    role = if (message.role == MessageRole.USER || message.role == MessageRole.TOOL) "user" else "model",
                    parts = parts
                )
            }
            val nativeTools = modelTools(provider, modelId)
                .filterNot { it == "url_context" && !allowUrlContext }
                .toMutableList()
            if (nativeSearch && !nativeTools.contains("google_search")) nativeTools.add("google_search")
            val tools = buildList {
                nativeTools.forEach { name ->
                    when (name) {
                        "google_search" -> add(GeminiTool(googleSearch = buildJsonObject {}))
                        "url_context" -> add(GeminiTool(urlContext = buildJsonObject {}))
                    }
                }
                if (functionTools.isNotEmpty()) {
                    add(
                        GeminiTool(
                            functionDeclarations = functionTools.map { tool ->
                                GeminiFunctionDeclaration(
                                    name = tool.name,
                                    description = tool.description,
                                    parameters = tool.parameters.toKotlinJsonObject().toGeminiSchema()
                                )
                            }
                        )
                    )
                }
            }.takeIf { it.isNotEmpty() }
            GeminiGenerateContentRequest(
                contents = contents,
                systemInstruction = systemPrompt?.let {
                    GeminiSystemInstruction(parts = listOf(GeminiPart(text = it)))
                },
                generationConfig = GeminiGenerationConfig(
                    temperature = temperature.coerceIn(0f, 2f).toDouble(),
                    topP = topP.coerceIn(0f, 1f).toDouble(),
                    thinkingConfig = effectiveReasoning.geminiBudget?.takeIf { it > 0 }?.let(::GeminiThinkingConfig)
                ),
                tools = tools
            ).toProviderJsonObject(GeminiGenerateContentRequest.serializer())
    }

    private fun anthropicRequestJson(
        messages: List<ChatMessage>,
        modelId: String,
        systemPrompt: String?,
        temperature: Float,
        topP: Float,
        searchContext: String?,
        isStream: Boolean,
        effectiveReasoning: ReasoningLevel,
        nativeSearch: Boolean,
        functionTools: List<ChatFunctionTool>
    ): JsonObject = run {
            val budget = effectiveReasoning.budgetTokens
            val thinking = budget != null && budget > 0
            val anthropicTools = buildList {
                if (nativeSearch) add(AnthropicTool(type = "web_search_20250305", name = "web_search"))
                functionTools.forEach { tool ->
                    add(
                        AnthropicTool(
                            name = tool.name,
                            description = tool.description,
                            inputSchema = tool.parameters.toKotlinJsonObject()
                        )
                    )
                }
            }.takeIf { it.isNotEmpty() }
            val systemText = listOfNotNull(
                systemPrompt,
                searchContext?.let { "You have access to web search results:\n$it\nUse them to answer accurately with citations." }
            ).joinToString("\n\n").takeIf { it.isNotBlank() }
            val anthropicMessages = mutableListOf<AnthropicMessage>()
            var pendingToolResults = mutableListOf<AnthropicContentBlock>()
            fun flushToolResults() {
                if (pendingToolResults.isEmpty()) return
                anthropicMessages.add(AnthropicMessage(role = "user", content = pendingToolResults))
                pendingToolResults = mutableListOf()
            }
            messages.filter { it.role != MessageRole.SYSTEM }.forEach { message ->
                if (message.role == MessageRole.TOOL) {
                    pendingToolResults.add(
                        AnthropicContentBlock(
                            type = "tool_result",
                            toolUseId = message.toolCallId.orEmpty(),
                            content = message.content
                        )
                    )
                    return@forEach
                }
                flushToolResults()
                val content = buildList {
                    message.imageParts().forEach { image ->
                        add(
                            AnthropicContentBlock(
                                type = "image",
                                source = AnthropicImageSource(
                                    type = "base64",
                                    mediaType = image.mimeType,
                                    data = image.base64Data.orEmpty()
                                )
                            )
                        )
                    }
                    val text = message.promptText()
                    if (text.isNotBlank()) add(AnthropicContentBlock(type = "text", text = text))
                    message.toolCalls.forEach { call ->
                        add(
                            AnthropicContentBlock(
                                type = "tool_use",
                                id = call.id,
                                name = call.name,
                                input = call.arguments.asJsonObject()
                            )
                        )
                    }
                }
                if (content.isEmpty()) return@forEach
                anthropicMessages.add(
                    AnthropicMessage(
                        role = if (message.role == MessageRole.USER) "user" else "assistant",
                        content = content
                    )
                )
            }
            flushToolResults()
            AnthropicMessagesRequest(
                model = modelId.ifBlank { "claude-3-5-sonnet-20241022" },
                maxTokens = if (thinking) budget!! + 4096 else 4096,
                stream = isStream,
                tools = anthropicTools,
                thinking = if (thinking) AnthropicThinking(type = "enabled", budgetTokens = budget!!) else null,
                temperature = if (thinking) null else temperature.toDouble().coerceIn(0.0, 1.0),
                topP = if (thinking) null else topP.toDouble().coerceIn(0.0, 1.0),
                system = systemText,
                messages = anthropicMessages
            ).toProviderJsonObject(AnthropicMessagesRequest.serializer())
    }

    private fun openAiRequestJson(
        provider: Provider,
        messages: List<ChatMessage>,
        modelId: String,
        systemPrompt: String?,
        temperature: Float,
        topP: Float,
        searchContext: String?,
        isStream: Boolean,
        effectiveReasoning: ReasoningLevel,
        mediaInput: MediaInputSupport,
        nativeSearch: Boolean,
        functionTools: List<ChatFunctionTool>
    ): JsonObject = run {
            val actualModel = modelId.ifBlank { "gpt-4o-mini" }
            val openAiMessages = buildList {
                if (systemPrompt != null && systemPrompt.isNotBlank()) {
                    add(OpenAiChatMessage(role = "system", content = JsonPrimitive(systemPrompt)))
                }
                if (searchContext != null) {
                    add(
                        OpenAiChatMessage(
                            role = "system",
                            content = JsonPrimitive("You have access to web search results:\n$searchContext\nUse them to answer accurately with citations.")
                        )
                    )
                }
                messages.forEach { message ->
                    if (message.role == MessageRole.SYSTEM && systemPrompt != null) return@forEach
                    if (message.role == MessageRole.TOOL) {
                        add(
                            OpenAiChatMessage(
                                role = "tool",
                                content = JsonPrimitive(message.content),
                                toolCallId = message.toolCallId.orEmpty(),
                                name = message.toolName?.takeIf { it.isNotBlank() }
                            )
                        )
                        return@forEach
                    }
                    val audioSendable = { a: Attachment -> mediaInput.audio && openAiAudioFormat(a.mimeType) != null }
                    val text = message.promptText(sendAudio = audioSendable)
                    val images = message.imageParts()
                    val audio = message.audioParts().filter(audioSendable)
                    if (text.isBlank() && images.isEmpty() && audio.isEmpty() && message.toolCalls.isEmpty()) return@forEach
                    val content: JsonElement = when {
                        message.role == MessageRole.USER && (images.isNotEmpty() || audio.isNotEmpty()) -> buildJsonArray {
                            add(OpenAiTextContentPart(text = text).toProviderJsonElement(OpenAiTextContentPart.serializer()))
                            images.forEach { image ->
                                add(
                                    OpenAiImageContentPart(
                                        imageUrl = OpenAiImageUrl("data:${image.mimeType};base64,${image.base64Data.orEmpty()}")
                                    ).toProviderJsonElement(OpenAiImageContentPart.serializer())
                                )
                            }
                            audio.forEach { clip ->
                                add(
                                    OpenAiInputAudioPart(
                                        inputAudio = OpenAiInputAudio(
                                            data = clip.base64Data.orEmpty(),
                                            format = openAiAudioFormat(clip.mimeType).orEmpty()
                                        )
                                    ).toProviderJsonElement(OpenAiInputAudioPart.serializer())
                                )
                            }
                        }
                        message.role == MessageRole.ASSISTANT && text.isBlank() && message.toolCalls.isNotEmpty() -> JsonNull
                        else -> JsonPrimitive(text)
                    }
                    val role = when (message.role) {
                        MessageRole.USER -> "user"
                        MessageRole.ASSISTANT -> "assistant"
                        MessageRole.SYSTEM -> "system"
                        MessageRole.TOOL -> "tool"
                    }
                    val calls = message.toolCalls.map { call ->
                        OpenAiToolCall(
                            id = call.id,
                            function = OpenAiToolCallFunction(name = call.name, arguments = call.arguments)
                        )
                    }.takeIf { it.isNotEmpty() }
                    val historyReasoning = if (
                        message.role == MessageRole.ASSISTANT &&
                        provider.models.firstOrNull { it.id == modelId }?.includeHistoryReasoning == true
                    ) message.reasoning?.takeIf { it.isNotBlank() } else null
                    add(OpenAiChatMessage(role = role, content = content, toolCalls = calls, reasoningContent = historyReasoning))
                }
            }
            val endpointHost = runCatching { java.net.URI(provider.baseUrl).host }.getOrNull()
            val tools = functionTools.map { tool ->
                OpenAiTool(
                    function = OpenAiFunctionDefinition(
                        name = tool.name,
                        description = tool.description,
                        parameters = tool.parameters.toKotlinJsonObject()
                    )
                )
            }.takeIf { it.isNotEmpty() }
            OpenAiChatRequest(
                model = actualModel,
                messages = openAiMessages,
                temperature = temperature.toDouble().coerceIn(0.0, 2.0),
                topP = topP.toDouble().coerceIn(0.0, 1.0),
                stream = isStream,
                streamOptions = if (isStream && provider.type == ProviderType.OPENAI && endpointHost.equals("api.openai.com", ignoreCase = true)) {
                    OpenAiStreamOptions(includeUsage = true)
                } else null,
                reasoningEffort = effectiveReasoning.effort,
                plugins = if (nativeSearch && provider.baseUrl.contains("openrouter.ai")) listOf(OpenAiPlugin(id = "web")) else null,
                tools = tools,
                toolChoice = if (functionTools.isNotEmpty()) "auto" else null
            ).toProviderJsonObject(OpenAiChatRequest.serializer())
    }


    internal fun buildRequestBody(
        provider: Provider,
        messages: List<ChatMessage>,
        modelId: String,
        systemPrompt: String?,
        temperature: Float,
        topP: Float,
        searchContext: String?,
        isStream: Boolean = true,
        reasoning: ReasoningLevel = ReasoningLevel.AUTO,
        nativeSearch: Boolean = false,
        functionTools: List<ChatFunctionTool> = emptyList(),
        allowUrlContext: Boolean = true
    ): RequestBody {
        val effectiveReasoning =
            if (provider.models.firstOrNull { it.id == modelId }?.supportsReasoning == false) ReasoningLevel.OFF else reasoning
        val lastMessage = messages.lastOrNull()
        val mediaInput = mediaInputFor(provider, modelId)
        val requestJson = when (provider.type) {
            ProviderType.GEMINI -> geminiRequestJson(provider = provider, messages = messages, modelId = modelId, systemPrompt = systemPrompt, temperature = temperature, topP = topP, searchContext = searchContext, effectiveReasoning = effectiveReasoning, lastMessage = lastMessage, mediaInput = mediaInput, nativeSearch = nativeSearch, functionTools = functionTools, allowUrlContext = allowUrlContext)
            ProviderType.ANTHROPIC -> anthropicRequestJson(messages = messages, modelId = modelId, systemPrompt = systemPrompt, temperature = temperature, topP = topP, searchContext = searchContext, isStream = isStream, effectiveReasoning = effectiveReasoning, nativeSearch = nativeSearch, functionTools = functionTools)
            else -> openAiRequestJson(provider = provider, messages = messages, modelId = modelId, systemPrompt = systemPrompt, temperature = temperature, topP = topP, searchContext = searchContext, isStream = isStream, effectiveReasoning = effectiveReasoning, mediaInput = mediaInput, nativeSearch = nativeSearch, functionTools = functionTools)
        }
        val modelBody = provider.models.find { it.id == modelId }?.customBody
        val mergedRequest = requestJson.toMutableMap()
        listOfNotNull(provider.customBody, modelBody).forEach { custom ->
            try {
                val customJson = appJson.parseToJsonElement(custom).jsonObject
                customJson.forEach { (key, value) ->
                    if (key != "model" && key != "messages" && key != "stream" && !(key == "tools" && functionTools.isNotEmpty())) {
                        mergedRequest[key] = value
                    }
                }
            } catch (error: Exception) {
                com.ariai.app.util.AppLog.warn(error)
            }
        }
        return providerRequestBody(JsonObject(mergedRequest), JsonObject.serializer())
    }

    internal fun parseGeminiResponse(json: JSONObject): String {
        return try {
            val candidates = json.optJSONArray("candidates") ?: return ""
            if (candidates.length() == 0) return ""
            val first = candidates.getJSONObject(0)
            val content = first.optJSONObject("content") ?: return ""
            val parts = content.optJSONArray("parts") ?: return ""
            if (parts.length() == 0) return ""
            buildString {
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    if (!part.optBoolean("thought", false)) append(part.optString("text", ""))
                }
            }
        } catch (e: Exception) {
            ""
        }
    }

    /** Speech or music from text. Pollinations uses GET /audio/{text}; OpenAI-style APIs use POST /audio/speech. */
    suspend fun generateAudio(
        provider: Provider,
        modelId: String,
        prompt: String,
        onProgress: (String) -> Unit = {}
    ): ByteArray = withContext(Dispatchers.IO) {
        val base = provider.baseUrl.trim().trimEnd('/')
        val isMusic = Regex("music|lyria|stable-audio|sound", RegexOption.IGNORE_CASE).containsMatchIn(modelId)
        val longClient = client.newBuilder()
            .readTimeout(5, TimeUnit.MINUTES)
            .callTimeout(10, TimeUnit.MINUTES)
            .build()
        onProgress(tx("Generating audio"))
        val request = if (base.contains("pollinations.ai")) {
            val origin = base.removeSuffix("/v1")
            val encodedPrompt = java.net.URLEncoder.encode(prompt, "UTF-8").replace("+", "%20")
            val encodedModel = java.net.URLEncoder.encode(modelId, "UTF-8")
            val voice = if (isMusic) "" else "&voice=alloy"
            Request.Builder().url("$origin/audio/$encodedPrompt?model=$encodedModel$voice").get()
        } else {
            val body = providerRequestBody(
                OpenAiAudioSpeechRequest(model = modelId, input = prompt, voice = "alloy"),
                OpenAiAudioSpeechRequest.serializer()
            )
            Request.Builder().url("$base/audio/speech").post(body)
        }
        request.addProviderHeaders(provider, modelId)
        longClient.executeCancellable(request.build()).use { r ->
            if (!r.isSuccessful) throw IllegalStateException("API Error ${r.code}: ${r.body?.readUtf8AtMost(HttpBodyLimits.ERROR_BYTES)?.take(200)}")
            r.body?.readBytesAtMost(HttpBodyLimits.AUDIO_BYTES) ?: throw IllegalStateException("Empty audio response")
        }
    }

    /** Veo on the Gemini API: start a long-running operation, poll it, then download the MP4. */
    private suspend fun generateVeo(provider: Provider, modelId: String, prompt: String, onProgress: (String) -> Unit): ByteArray {
        val base = provider.baseUrl.trim().trimEnd('/')
        suspend fun keyed(b: Request.Builder): Request.Builder = b.addProviderHeaders(provider, modelId)
        onProgress("Sending request")
        val body = providerRequestBody(
            VeoPredictRequest(instances = listOf(VeoInstance(prompt = prompt))),
            VeoPredictRequest.serializer()
        )
        val opName = client.executeCancellable(keyed(Request.Builder().url("$base/models/$modelId:predictLongRunning").post(body)).build()).use { r ->
            val text = r.body?.readUtf8AtMost(HttpBodyLimits.JSON_BYTES).orEmpty()
            if (!r.isSuccessful) throw IllegalStateException("Video submit failed: ${r.code} ${text.take(160)}")
            JSONObject(text).optString("name").ifBlank { throw IllegalStateException("No operation returned") }
        }

        val started = System.currentTimeMillis()
        val timeoutMs = 15 * 60_000L
        var lastPoll = 0L
        var bytes: ByteArray? = null
        while (bytes == null) {
            kotlinx.coroutines.delay(1_000)
            val now = System.currentTimeMillis()
            if (now - started > timeoutMs) throw IllegalStateException("Video timed out")
            if (now - lastPoll >= 5_000) {
                lastPoll = now
                val op = client.executeCancellable(keyed(Request.Builder().url("$base/$opName").get()).build()).use { r ->
                    if (!r.isSuccessful) throw IllegalStateException("Video status failed: ${r.code}")
                    JSONObject(r.body?.readUtf8AtMost(HttpBodyLimits.JSON_BYTES).orEmpty())
                }
                op.optJSONObject("error")?.let { err ->
                    throw IllegalStateException(err.optString("message").ifBlank { "Video generation failed" })
                }
                if (op.optBoolean("done")) {
                    val response = op.optJSONObject("response")
                    val first = (response?.optJSONObject("generateVideoResponse")?.optJSONArray("generatedSamples")
                        ?: response?.optJSONArray("generatedVideos"))?.optJSONObject(0)
                    val uri = first?.optJSONObject("video")?.optString("uri").orEmpty()
                    if (uri.isBlank()) throw IllegalStateException("No video in the response. It may have been blocked by the safety filter.")
                    val downloadUrl = parseSecureHttpsUrl(uri)
                    val downloadRequest = Request.Builder().url(downloadUrl).get().apply {
                        // Veo may return a signed URL on a separate storage host. Never forward provider
                        // API keys or custom headers across origins.
                        if (shouldSendVeoCredentials(base, downloadUrl)) addProviderHeaders(provider, modelId)
                    }.build()
                    bytes = client.executeCancellable(downloadRequest).use { r ->
                        if (!r.isSuccessful) throw IllegalStateException("Video download failed: ${r.code}")
                        r.body?.readBytesAtMost(HttpBodyLimits.VIDEO_BYTES) ?: throw IllegalStateException("Empty video")
                    }
                }
            }
            if (bytes == null) {
                val secs = ((now - started) / 1000).toInt()
                onProgress("Generating video · Rendering · %02d:%02d".format(secs / 60, secs % 60))
            }
        }
        return bytes ?: throw IllegalStateException("Video timed out")
    }

    /**
     * Starts an async video job, then waits until it finishes and returns the MP4 bytes.
     * [onProgress] gets a short status line with the elapsed time, updated every second.
     */
    suspend fun generateVideo(
        provider: Provider,
        modelId: String,
        prompt: String,
        onProgress: (String) -> Unit = {}
    ): ByteArray = withContext(Dispatchers.IO) {
        val base = provider.baseUrl.trim().trimEnd('/')
        suspend fun auth(b: Request.Builder): Request.Builder = b.addProviderHeaders(provider, modelId)
        if (base.contains("pollinations.ai")) {
            onProgress("Rendering")
            val origin = base.removeSuffix("/v1")
            val encodedPrompt = java.net.URLEncoder.encode(prompt, "UTF-8").replace("+", "%20")
            val encodedModel = java.net.URLEncoder.encode(modelId, "UTF-8")
            val longClient = client.newBuilder()
                .readTimeout(10, java.util.concurrent.TimeUnit.MINUTES)
                .callTimeout(15, java.util.concurrent.TimeUnit.MINUTES)
                .build()
            val request = auth(Request.Builder().url("$origin/video/$encodedPrompt?model=$encodedModel").get()).build()
            longClient.executeCancellable(request).use { r ->
                if (!r.isSuccessful) throw IllegalStateException("API Error ${r.code}: ${r.body?.readUtf8AtMost(HttpBodyLimits.ERROR_BYTES)?.take(200)}")
                return@withContext r.body?.readBytesAtMost(HttpBodyLimits.VIDEO_BYTES) ?: throw IllegalStateException("Empty video response")
            }
        }
        if (provider.type == ProviderType.GEMINI) {
            return@withContext generateVeo(provider, modelId, prompt, onProgress)
        }
        onProgress("Sending request")
        val submitBody = providerRequestBody(
            VideoGenerationRequest(model = modelId, prompt = prompt),
            VideoGenerationRequest.serializer()
        )
        val jobId = client.executeCancellable(auth(Request.Builder().url("$base/videos").post(submitBody)).build()).use { r ->
            val text = r.body?.readUtf8AtMost(HttpBodyLimits.JSON_BYTES).orEmpty()
            if (!r.isSuccessful) throw IllegalStateException("Video submit failed: ${r.code} ${text.take(160)}")
            JSONObject(text).optString("id").ifBlank { throw IllegalStateException("No job id returned") }
        }

        val started = System.currentTimeMillis()
        val timeoutMs = 15 * 60_000L
        var state = "queued"
        var lastPoll = 0L
        while (true) {
            kotlinx.coroutines.delay(1_000)
            val now = System.currentTimeMillis()
            if (now - started > timeoutMs) throw IllegalStateException("Video timed out")
            // Poll the job every 5 seconds; the elapsed timer still ticks every second.
            if (now - lastPoll >= 5_000) {
                lastPoll = now
                val status = client.executeCancellable(auth(Request.Builder().url("$base/videos/$jobId").get()).build()).use { r ->
                    if (!r.isSuccessful) throw IllegalStateException("Video status failed: ${r.code}")
                    JSONObject(r.body?.readUtf8AtMost(HttpBodyLimits.JSON_BYTES).orEmpty())
                }
                state = status.optString("status", state)
                if (state == "completed") break
                if (state == "failed" || state == "cancelled" || state == "expired") {
                    throw IllegalStateException(status.optString("error").ifBlank { "Video generation $state" })
                }
            }
            val label = when (state) {
                "queued", "pending" -> "In queue"
                "in_progress", "running", "processing" -> "Rendering"
                else -> state.replaceFirstChar { it.uppercaseChar() }
            }
            val secs = ((now - started) / 1000).toInt()
            onProgress("Generating video · $label · %02d:%02d".format(secs / 60, secs % 60))
        }
        client.executeCancellable(auth(Request.Builder().url("$base/videos/$jobId/content?index=0").get()).build()).use { r ->
            if (!r.isSuccessful) throw IllegalStateException("Video download failed: ${r.code}")
            r.body?.readBytesAtMost(HttpBodyLimits.VIDEO_BYTES) ?: throw IllegalStateException("Empty video")
        }
    }
}

/** True when the provider can search the web itself (Gemini, Anthropic, OpenRouter). */
fun supportsNativeSearch(provider: Provider): Boolean =
    provider.type == ProviderType.GEMINI || provider.type == ProviderType.ANTHROPIC || provider.baseUrl.contains("openrouter.ai")
