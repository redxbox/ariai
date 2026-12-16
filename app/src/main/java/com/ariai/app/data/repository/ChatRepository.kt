package com.ariai.app.data.repository

import com.ariai.app.data.local.*
import com.ariai.app.data.models.*
import com.ariai.app.data.remote.AIClient
import com.ariai.app.data.remote.SearchClient
import com.ariai.app.data.remote.ToolExecutionUpdate
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.emitAll
import com.ariai.app.data.models.AttachmentType
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.collect

sealed interface AgentChatEvent {
    data object ModelStepStarted : AgentChatEvent
    data class TextDelta(val text: String) : AgentChatEvent
    data object ClearTextPreview : AgentChatEvent
    data object CommitTextPreview : AgentChatEvent
    data class ToolProgress(val update: ToolExecutionUpdate) : AgentChatEvent
    data class Completed(val answer: String, val reasoning: String = "") : AgentChatEvent
}

class ChatRepository(
    private val db: AppDatabase,
    private val aiClient: AIClient,
    private val searchClient: SearchClient
) {
    // Providers - crash-proof
    fun getProviders(): Flow<List<Provider>> = db.providerDao().getAllProviders()
        .map { list ->
            try {
                list.map { it.toModel() }
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) {
                com.ariai.app.util.AppLog.warn(e, "row parse failed")
                emptyList()
            }
        }
        .catch { e ->
            com.ariai.app.util.AppLog.warn(e, "list flow failed")
            emit(emptyList())
        }

    /** Asks the provider's API which models it supports. Throws on failure. */
    suspend fun fetchModels(provider: Provider): List<AIModel> = aiClient.listModels(provider)

    suspend fun getProviderById(id: String): Provider? = try {
        db.providerDao().getProviderById(id)?.toModel()
    } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) {
        com.ariai.app.util.AppLog.warn(e, "provider row")
        null
    }

    suspend fun saveProvider(provider: Provider): Boolean = persistWithResult(
        prepare = {
            withContext(Dispatchers.IO) {
                var entity = provider.toEntity()
                val needsStoredCiphertext =
                    (provider.apiKeyNeedsReentry && provider.apiKey.isBlank()) ||
                        provider.providerConfigNeedsReentry || provider.oauthStateNeedsReentry
                if (needsStoredCiphertext) {
                    val stored = db.providerDao().getProviderById(provider.id)
                    if (stored != null) {
                        if (provider.apiKeyNeedsReentry && provider.apiKey.isBlank()) {
                            // Preserve the key if a non-key setting (for example enabled state) is saved.
                            entity = entity.copy(apiKey = stored.apiKey)
                        }
                        if (provider.providerConfigNeedsReentry) {
                            // Preserve locked config ciphertext until the user explicitly re-enters it.
                            entity = entity.copy(
                                customHeaders = stored.customHeaders,
                                customBody = stored.customBody,
                                modelsJson = stored.modelsJson
                            )
                        }
                        if (provider.oauthStateNeedsReentry) {
                            entity = entity.copy(oauthState = stored.oauthState)
                        }
                    }
                }
                entity
            }
        },
        persist = { entity -> db.providerDao().insertProvider(entity) },
        onFailure = { com.ariai.app.util.AppLog.warn(it, "saveProvider") }
    )

    /** Encrypts legacy plaintext provider credentials and custom request configuration in place. */
    suspend fun migrateProviderKeysToEncrypted() {
        val providers = try {
            db.providerDao().getAllProvidersSync()
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) {
            com.ariai.app.util.AppLog.warn(e, "provider secret migration")
            return
        }
        providers.forEach { entity ->
            val updated = runCatching {
                entity.copy(
                    apiKey = encryptLegacyValue(entity.apiKey),
                    customHeaders = encryptLegacyValue(entity.customHeaders),
                    customBody = entity.customBody?.let(::encryptLegacyValue),
                    modelsJson = encryptLegacyValue(entity.modelsJson),
                    oauthState = entity.oauthState?.let(::encryptLegacyValue)
                )
            }.onFailure { com.ariai.app.util.AppLog.warn(it, "provider secret migration") }.getOrNull()
            if (updated != null && updated != entity) {
                runCatching {
                    db.providerDao().migrateProviderSecretsIfUnchanged(
                        id = entity.id,
                        oldApiKey = entity.apiKey,
                        oldCustomHeaders = entity.customHeaders,
                        oldCustomBody = entity.customBody,
                        oldModelsJson = entity.modelsJson,
                        oldOauthState = entity.oauthState,
                        apiKey = updated.apiKey,
                        customHeaders = updated.customHeaders,
                        customBody = updated.customBody,
                        modelsJson = updated.modelsJson,
                        oauthState = updated.oauthState
                    )
                }.onFailure { com.ariai.app.util.AppLog.warn(it, "provider secret migration") }
            }
        }
    }

    private fun encryptLegacyValue(value: String): String =
        if (value.isBlank() || value.startsWith("enc1:")) value else com.ariai.app.util.KeyVault.encrypt(value)

    /** Chats whose messages contain [text]. Used by the drawer search. */
    suspend fun chatIdsContaining(text: String): Set<String> = try {
        val escaped = text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        db.messageDao().chatIdsContaining(escaped).toSet()
    } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) {
        com.ariai.app.util.AppLog.warn(e, "chat search")
        emptySet()
    }

    suspend fun deleteProvider(id: String) {
        try {
            db.providerDao().deleteById(id)
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) { com.ariai.app.util.AppLog.warn(e) }
    }

    // Chats
    fun getChats(): Flow<List<Chat>> = db.chatDao().getAllChats()
        .map { list ->
            list.mapNotNull { entity ->
                if (entity.id.isBlank()) {
                    com.ariai.app.util.AppLog.warn(
                        IllegalStateException("Ignoring chat row with a blank ID"),
                        "getChats"
                    )
                    null
                } else {
                    runCatching { entity.toModel() }
                        .onFailure { com.ariai.app.util.AppLog.warn(it, "map chat") }
                        .getOrNull()
                }
            }.sortedByDescending { it.updatedAt }
        }
        .catch { e ->
            com.ariai.app.util.AppLog.warn(e, "list flow failed")
            emit(emptyList())
        }

    suspend fun getChatById(id: String): Chat? = try {
        db.chatDao().getChatById(id)?.toModel()
    } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) {
        com.ariai.app.util.AppLog.warn(e, "chat row")
        null
    }

    /** Returns whether the chat row was persisted; failures are logged for device diagnostics. */
    suspend fun saveChat(chat: Chat): Boolean {
        if (chat.id.isBlank()) {
            com.ariai.app.util.AppLog.warn(IllegalArgumentException("Cannot save a chat with a blank ID"), "saveChat")
            return false
        }
        return persistWithResult(
            prepare = { chat.toEntity() },
            persist = { entity -> db.chatDao().insertChat(entity) },
            onFailure = { com.ariai.app.util.AppLog.warn(it, "saveChat") }
        )
    }

    suspend fun deleteChat(id: String) {
        try {
            val removedPaths = db.withTransaction {
                val removedMessages = db.messageDao().getMessagesForChatSync(id)
                db.messageDao().deleteMessagesForChat(id)
                db.chatDao().deleteById(id)
                removedMessages.flatMap { it.storagePaths() }.toSet()
            }
            deleteUnreferencedMedia(removedPaths)
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) {
            com.ariai.app.util.AppLog.warn(e, "deleteChat")
        }
    }

    // Messages
    fun getMessages(chatId: String): Flow<List<ChatMessage>> =
        db.messageDao().getMessagesForChat(chatId)
            .map { list ->
                try {
                    // The DAO already orders by timestamp; keep mapping off the UI dispatcher.
                    list.map { it.toModel() }
                } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) {
                    com.ariai.app.util.AppLog.warn(e, "messages parse failed")
                    emptyList()
                }
            }
            .catch { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                com.ariai.app.util.AppLog.warn(e, "list flow failed")
                emit(emptyList())
            }
            .flowOn(Dispatchers.IO)

    suspend fun getMessageStats(): List<com.ariai.app.data.local.MessageStatRow> = withContext(Dispatchers.IO) {
        try {
            db.messageDao().getMessageStats()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            com.ariai.app.util.AppLog.warn(e, "message stats read")
            emptyList()
        }
    }

    suspend fun getMessagesSync(chatId: String): List<ChatMessage> = withContext(Dispatchers.IO) {
        try {
            // The DAO already orders by timestamp; mapping and attachment parsing can be O(history size).
            db.messageDao().getMessagesForChatSync(chatId).map { it.toModel() }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            com.ariai.app.util.AppLog.warn(e, "messages sync read")
            emptyList()
        }
    }

    suspend fun getMessageById(id: String): ChatMessage? = try {
        db.messageDao().getMessageById(id)?.toModel()
    } catch (e: Exception) {
        com.ariai.app.util.AppLog.warn(e, "message row")
        null
    }

    /** Returns false when the message could not be stored, so the caller can tell the user. */
    suspend fun saveMessage(message: ChatMessage): Boolean {
        val createdFiles = mutableListOf<java.io.File>()
        return try {
            val stored = persistAttachments(message, createdFiles)
            db.withTransaction {
                val chat = db.chatDao().getChatById(message.chatId) ?: recoverMissingChat(message)
                db.messageDao().insertMessage(stored.toEntity())
                db.chatDao().insertChat(chat.copy(updatedAt = System.currentTimeMillis()))
            }
            true
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) {
            deleteCreatedFiles(createdFiles)
            if (e is kotlinx.coroutines.CancellationException) throw e
            com.ariai.app.util.AppLog.warn(e, "saveMessage")
            false
        }
    }

    /** Copies every attachment into permanent storage, recording each new file so a failed save can remove it. */
    private suspend fun persistAttachments(message: ChatMessage, createdFiles: MutableList<java.io.File>): ChatMessage =
        withContext(Dispatchers.IO) {
            message.copy(attachments = message.attachments.map { attachment ->
                attachment.persisted { createdFiles += it }
            })
        }

    private suspend fun deleteCreatedFiles(createdFiles: List<java.io.File>) {
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
            createdFiles.forEach { it.delete() }
        }
    }

    /**
     * Recreates the chat row for a message whose chat is missing. Only user messages recover, so a late
     * assistant error cannot resurrect a deleted chat. IGNORE avoids overwriting a row inserted concurrently.
     */
    private suspend fun recoverMissingChat(message: ChatMessage): ChatEntity {
        if (message.role != MessageRole.USER) {
            throw IllegalStateException(
                "Cannot save ${message.role} message because chat row ${message.chatId} does not exist"
            )
        }
        // A first user send must not be lost just because the screen's chat row was
        // not present when this transaction began.
        db.chatDao().insertChatIfAbsent(
            ChatEntity(
                id = message.chatId,
                title = "New Chat",
                createdAt = message.timestamp,
                updatedAt = message.timestamp,
                providerId = message.providerId,
                modelId = message.modelId,
                agentId = null,
                systemPrompt = null,
                isPinned = false,
                isArchived = false,
                memoryEnabled = false
            )
        )
        com.ariai.app.util.AppLog.warn(
            IllegalStateException("Recovered missing chat row for chatId=${message.chatId}"),
            "saveMessage"
        )
        return db.chatDao().getChatById(message.chatId)
            ?: throw IllegalStateException("Could not recreate chat row for chatId=${message.chatId}")
    }

    suspend fun deleteMessage(id: String) {
        try {
            val removedPaths = db.withTransaction {
                val removed = db.messageDao().getMessageById(id)
                db.messageDao().deleteById(id)
                removed?.storagePaths().orEmpty()
            }
            deleteUnreferencedMedia(removedPaths)
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) {
            com.ariai.app.util.AppLog.warn(e, "deleteMessage")
        }
    }

    private suspend fun deleteUnreferencedMedia(paths: Set<String>) {
        if (paths.isEmpty()) return
        val remainingReferences = db.messageDao().getAllMessagesSync()
            .flatMapTo(mutableSetOf()) { it.storagePaths() }
        withContext(Dispatchers.IO) {
            (paths - remainingReferences).forEach { ImageStore.deleteOwnedFile(it) }
        }
    }

    /** Bytes of generated media, not counting files that a message still references. */
    suspend fun generatedMediaBytes(): Long = withContext(Dispatchers.IO) {
        ImageStore.generatedBytes(referencedMediaPaths())
    }

    /** Every generated file, with the chats whose messages still point at it. */
    suspend fun generatedMediaItems(): List<GeneratedMediaItem> = withContext(Dispatchers.IO) {
        val chatsByPath = HashMap<String, MutableSet<String>>()
        db.messageDao().getAllMessagesSync().forEach { message ->
            message.storagePaths().forEach { path ->
                chatsByPath.getOrPut(canonicalKey(path)) { mutableSetOf() }.add(message.chatId)
            }
        }
        ImageStore.generatedFiles().map { file ->
            GeneratedMediaItem(
                path = file.absolutePath,
                name = file.name,
                bytes = file.length(),
                chatIds = chatsByPath[canonicalKey(file.absolutePath)].orEmpty()
            )
        }.sortedByDescending { it.bytes }
    }

    /** Deletes the chosen generated files. Messages keep their references, which then show as missing. */
    suspend fun deleteGeneratedMedia(paths: Set<String>): Int = withContext(Dispatchers.IO) {
        paths.count { ImageStore.deleteGeneratedFile(it) }
    }

    /** Deletes generated media but keeps files that a message still references. */
    suspend fun clearGeneratedMedia(): Int = withContext(Dispatchers.IO) {
        ImageStore.clearGenerated(referencedMediaPaths())
    }

    private suspend fun referencedMediaPaths(): Set<String> {
        val paths = mutableSetOf<String>()
        db.messageDao().getAllMessagesSync().forEach { paths += it.storagePaths() }
        return paths
    }

    private fun canonicalKey(path: String): String = runCatching { java.io.File(path).canonicalPath }.getOrDefault(path)

    // Agents
    fun getAgents(): Flow<List<Agent>> = db.agentDao().getAllAgents()
        .map { list ->
            try {
                if (list.isEmpty()) {
                    // Insert built-in agents on first run
                    try {
                        getBuiltInAgents().forEach { agent ->
                            db.agentDao().insertAgent(agent.toEntity())
                        }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) { com.ariai.app.util.AppLog.warn(e) }
                    getBuiltInAgents()
                } else {
                    list.map { it.toModel() }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) {
                com.ariai.app.util.AppLog.warn(e, "agents parse; using built-ins")
                getBuiltInAgents()
            }
        }
        .catch { e ->
            com.ariai.app.util.AppLog.warn(e, "agents flow failed")
            emit(getBuiltInAgents())
        }

    suspend fun saveAgent(agent: Agent) {
        try {
            db.agentDao().insertAgent(agent.toEntity())
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) { com.ariai.app.util.AppLog.warn(e) }
    }

    suspend fun deleteAgent(id: String) {
        try {
            db.agentDao().deleteById(id)
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) { com.ariai.app.util.AppLog.warn(e) }
    }

    // AI Operations - with error handling
    fun agentChat(
        provider: Provider,
        messages: List<ChatMessage>,
        modelId: String,
        systemPrompt: String?,
        tools: List<com.ariai.app.data.remote.ChatFunctionTool>,
        temperature: Float = 0.7f,
        topP: Float = 1.0f,
        searchContext: String? = null,
        reasoning: ReasoningLevel = ReasoningLevel.AUTO,
        nativeSearch: Boolean = false,
        maxSteps: Int = 6,
        contextWindow: Int = 8192,
        allowUrlContext: Boolean = true,
        onUsage: (TokenUsage) -> Unit = {},
        onToolProgress: (ToolExecutionUpdate) -> Unit = {}
    ): Flow<String> = kotlinx.coroutines.flow.flow {
        val readyMessages = messages.map { m -> m.copy(attachments = m.attachments.map { it.hydrated() }) }
        val toolBudget = ((contextWindow.coerceAtLeast(4096).toLong() * 3L) / 2L).coerceAtMost(20_000L).toInt()
        val loop = com.ariai.app.data.remote.AgentLoop(maxSteps = maxSteps, maxTotalToolChars = toolBudget)
        val answer = loop.run(
            initialMessages = readyMessages,
            tools = tools,
            onToolProgress = { update -> onToolProgress(update) }
        ) { stepMessages, stepTools, recovery ->
            val stepPrompt = if (recovery) {
                listOfNotNull(
                    systemPrompt,
                    "Do not answer with an acknowledgement or progress-only message. Complete the request now using the available tool results, or clearly ask for the exact missing input. If a tool step limit was reached, summarize only what was actually retrieved."
                ).joinToString("\n\n")
            } else systemPrompt
            val step = aiClient.chatCompletionStep(
                provider = provider,
                messages = stepMessages,
                modelId = modelId,
                systemPrompt = stepPrompt,
                tools = stepTools,
                temperature = temperature,
                topP = topP,
                searchContext = searchContext,
                reasoning = reasoning,
                nativeSearch = nativeSearch,
                allowUrlContext = allowUrlContext
            )
            step.usage?.let(onUsage)
            step
        }
        emit(answer)
    }.flowOn(Dispatchers.IO)

    /** Streams both provisional answer text and progress while the agent executes tools. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun agentChatStream(
        provider: Provider,
        messages: List<ChatMessage>,
        modelId: String,
        systemPrompt: String?,
        tools: List<com.ariai.app.data.remote.ChatFunctionTool>,
        temperature: Float = 0.7f,
        topP: Float = 1.0f,
        searchContext: String? = null,
        reasoning: ReasoningLevel = ReasoningLevel.AUTO,
        nativeSearch: Boolean = false,
        stream: Boolean = true,
        maxSteps: Int = 6,
        contextWindow: Int = 8192,
        allowUrlContext: Boolean = true,
        onUsage: (TokenUsage) -> Unit = {}
    ): Flow<AgentChatEvent> = kotlinx.coroutines.flow.channelFlow {
        val readyMessages = messages.map { message ->
            message.copy(attachments = message.attachments.map { it.hydrated() })
        }
        val toolBudget = ((contextWindow.coerceAtLeast(4096).toLong() * 3L) / 2L)
            .coerceAtMost(20_000L).toInt()
        val loop = com.ariai.app.data.remote.AgentLoop(maxSteps = maxSteps, maxTotalToolChars = toolBudget)
        val reasoningParts = StringBuilder()
        val answer = loop.runStreaming(
            initialMessages = readyMessages,
            tools = tools,
            onToolProgress = { update -> send(AgentChatEvent.ToolProgress(update)) },
            onTextDelta = { text -> send(AgentChatEvent.TextDelta(text)) },
            onDiscardText = { send(AgentChatEvent.ClearTextPreview) },
            onCommitText = { send(AgentChatEvent.CommitTextPreview) }
        ) { stepMessages, stepTools, recovery, onTextDelta ->
            val stepPrompt = if (recovery) {
                listOfNotNull(
                    systemPrompt,
                    "Do not answer with an acknowledgement or progress-only message. Complete the request now using the available tool results, or clearly ask for the exact missing input. If a tool step limit was reached, summarize only what was actually retrieved."
                ).joinToString("\n\n")
            } else systemPrompt
            var receivedDelta = false
            var completedStep: com.ariai.app.data.remote.AgentStep? = null
            try {
                send(AgentChatEvent.ModelStepStarted)
                aiClient.chatCompletionStepStream(
                    provider = provider,
                    messages = stepMessages,
                    modelId = modelId,
                    systemPrompt = stepPrompt,
                    tools = stepTools,
                    temperature = temperature,
                    topP = topP,
                    searchContext = searchContext,
                    reasoning = reasoning,
                    nativeSearch = nativeSearch,
                    stream = stream,
                    allowUrlContext = allowUrlContext,
                    onUsage = onUsage
                ).collect { event ->
                    when (event) {
                        is com.ariai.app.data.remote.AgentStepStreamEvent.TextDelta -> {
                            if (event.text.isNotEmpty()) {
                                receivedDelta = true
                                onTextDelta(event.text)
                            }
                        }
                        is com.ariai.app.data.remote.AgentStepStreamEvent.Completed -> {
                            completedStep = event.step
                            event.step.usage?.let(onUsage)
                            if (!receivedDelta && event.step.text.isNotEmpty()) {
                                receivedDelta = true
                                onTextDelta(event.step.text)
                            }
                        }
                    }
                }
            } catch (unsupported: com.ariai.app.data.remote.StreamingNotSupportedException) {
                // Retry exactly once without SSE only when the endpoint rejected streaming before
                // any text arrived. Never repeat a partially completed/billable model response.
                if (!stream || receivedDelta) throw unsupported
                val fallback = aiClient.chatCompletionStep(
                    provider = provider,
                    messages = stepMessages,
                    modelId = modelId,
                    systemPrompt = stepPrompt,
                    tools = stepTools,
                    temperature = temperature,
                    topP = topP,
                    searchContext = searchContext,
                    reasoning = reasoning,
                    nativeSearch = nativeSearch,
                    allowUrlContext = allowUrlContext
                )
                fallback.usage?.let(onUsage)
                if (fallback.text.isNotEmpty()) onTextDelta(fallback.text)
                completedStep = fallback
            }
            val step = completedStep ?: throw java.io.IOException("The provider closed the streamed response without a result")
            if (step.text.isBlank() && step.toolCalls.isEmpty()) {
                throw java.io.IOException("The provider returned neither a reply nor a tool call")
            }
            if (step.reasoning.isNotBlank()) reasoningParts.append(step.reasoning)
            step
        }
        send(AgentChatEvent.Completed(answer, reasoningParts.toString()))
    }.flowOn(Dispatchers.IO)

    fun streamChat(
        provider: Provider,
        messages: List<ChatMessage>,
        modelId: String,
        systemPrompt: String?,
        temperature: Float = 0.7f,
        topP: Float = 1.0f,
        searchContext: String? = null,
        reasoning: ReasoningLevel = ReasoningLevel.AUTO,
        nativeSearch: Boolean = false,
        stream: Boolean = true,
        allowUrlContext: Boolean = true,
        onUsage: (TokenUsage) -> Unit = {}
    ): Flow<String> = kotlinx.coroutines.flow.flow {
        // Load stored attachment bytes here, off the main thread, right before the request.
        val ready = messages.map { m -> m.copy(attachments = m.attachments.map { it.hydrated() }) }
        emitAll(aiClient.chatCompletionStream(
            provider = provider,
            messages = ready,
            modelId = modelId,
            systemPrompt = systemPrompt,
            temperature = temperature,
            topP = topP,
            searchContext = searchContext,
            reasoning = reasoning,
            nativeSearch = nativeSearch,
            stream = stream,
            allowUrlContext = allowUrlContext,
            onUsage = onUsage
        ))
    }
        // Network work must not run on the main thread.
        .flowOn(Dispatchers.IO)

    suspend fun editImage(
        provider: Provider,
        model: String,
        image: java.io.File,
        prompt: String,
        mask: java.io.File? = null
    ) = withContext(Dispatchers.IO) { aiClient.editImage(provider, model, image, prompt, mask) }

    suspend fun imageBytes(image: com.ariai.app.data.models.GeneratedImage): ByteArray =
        aiClient.imageBytes(image)

    suspend fun generateAudio(
        provider: Provider,
        modelId: String,
        prompt: String,
        onProgress: (String) -> Unit = {}
    ): ByteArray = withContext(Dispatchers.IO) { aiClient.generateAudio(provider, modelId, prompt, onProgress) }

    suspend fun generateVideo(
        provider: Provider,
        modelId: String,
        prompt: String,
        onProgress: (String) -> Unit = {}
    ): ByteArray = withContext(Dispatchers.IO) { aiClient.generateVideo(provider, modelId, prompt, onProgress) }

    suspend fun generateImage(provider: Provider, request: ImageGenRequest) = 
        withContext(Dispatchers.IO) { aiClient.generateImage(provider, request) }

    suspend fun searchWeb(query: String, searchProvider: SearchProvider): SearchResponse =
        searchClient.search(query, searchProvider)

    fun formatSearchForLLM(response: SearchResponse) = try {
        searchClient.formatResultsForLLM(response)
    } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) {
        "Search failed: ${e.message}"
    }

    // Mappers with safety
    /** OAuth2 settings when every required endpoint, client id and scope list is present and valid. */
    private fun ProviderEntity.oauthConfigOrNull(): OAuth2Config? {
        if (
            oauthAuthorizationEndpoint.isNullOrBlank() || oauthTokenEndpoint.isNullOrBlank() ||
            oauthClientId.isNullOrBlank() || oauthScopes == null
        ) return null
        return runCatching {
            OAuth2Config(
                authorizationEndpoint = oauthAuthorizationEndpoint.orEmpty(),
                tokenEndpoint = oauthTokenEndpoint.orEmpty(),
                clientId = oauthClientId.orEmpty(),
                scopes = oauthScopes.orEmpty(),
                redirectUri = oauthRedirectUri ?: OAuth2Config.DEFAULT_REDIRECT_URI
            ).requireValid()
        }.getOrNull()
    }

    /** Stored provider type, or the generic OpenAI-compatible type when the stored value is unknown. */
    private fun ProviderEntity.providerTypeOrDefault(): ProviderType =
        try {
            ProviderType.valueOf(type)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            com.ariai.app.util.AppLog.warn(e, "provider type")
            ProviderType.OPENAI_COMPATIBLE
        }

    private fun parseHeadersOrEmpty(decryptedHeaders: String?): Map<String, String> =
        try {
            Converters().toStringMap(decryptedHeaders.orEmpty())
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            com.ariai.app.util.AppLog.warn(e, "custom headers parse")
            emptyMap()
        }

    /** Stored model JSON, or "[]" when it is still encrypted and could not be decrypted. */
    private fun ProviderEntity.safeModelsJson(decryptedModels: String?): String =
        decryptedModels ?: if (modelsJson.startsWith("enc1:")) "[]" else modelsJson

    /** Parses the stored models; a provider saved before model storage existed starts with the defaults. */
    private fun ProviderEntity.modelsWithDefaults(json: String, providerType: ProviderType): List<AIModel> =
        modelsFromJson(json).ifEmpty {
            if (json == "[]") getDefaultModelsForType(providerType, id) else emptyList()
        }

    private fun ProviderEntity.toModel(): Provider {
        val keyVault = com.ariai.app.util.KeyVault
        val decryptedKey = keyVault.decryptOrNull(apiKey)
        val decryptedHeaders = keyVault.decryptOrNull(customHeaders)
        val decryptedBody = customBody?.let(keyVault::decryptOrNull)
        val decryptedModels = keyVault.decryptOrNull(modelsJson)
        val parsedAuthType = runCatching { ProviderAuthType.valueOf(authType) }
            .getOrDefault(ProviderAuthType.API_KEY)
        val decryptedOAuthState = oauthState?.let(keyVault::decryptOrNull)
        val oauthStateNeedsReentry = oauthStateNeedsReentry(parsedAuthType, decryptedOAuthState)
        val oauthConfig = oauthConfigOrNull()
        val apiKeyNeedsReentry = parsedAuthType == ProviderAuthType.API_KEY && apiKey.startsWith("enc1:") && decryptedKey == null
        val providerConfigNeedsReentry = providerConfigNeedsReentry(decryptedHeaders, decryptedBody, decryptedModels)
        val providerType = providerTypeOrDefault()
        val safeModelsJson = safeModelsJson(decryptedModels)
        return try {
            Provider(
                id = id,
                name = name,
                type = providerType,
                baseUrl = baseUrl,
                apiKey = decryptedKey.orEmpty(),
                enabled = enabled,
                customHeaders = parseHeadersOrEmpty(decryptedHeaders),
                customBody = decryptedBody,
                createdAt = createdAt,
                apiKeyNeedsReentry = apiKeyNeedsReentry,
                providerConfigNeedsReentry = providerConfigNeedsReentry,
                authType = parsedAuthType,
                oauthConfig = oauthConfig,
                oauthStateJson = decryptedOAuthState,
                oauthStateNeedsReentry = oauthStateNeedsReentry,
                models = modelsWithDefaults(safeModelsJson, providerType)
            )
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            com.ariai.app.util.AppLog.warn(e, "provider toModel")
            fallbackProvider(decryptedKey, apiKeyNeedsReentry, providerConfigNeedsReentry)
        }
    }

    /** A minimal, usable provider for a row that could not be fully parsed, so the list still loads. */
    private fun ProviderEntity.fallbackProvider(
        decryptedKey: String?,
        apiKeyNeedsReentry: Boolean,
        providerConfigNeedsReentry: Boolean
    ): Provider = Provider(
        id = id,
        name = name.ifBlank { "Unknown" },
        type = ProviderType.OPENAI_COMPATIBLE,
        baseUrl = baseUrl.ifBlank { "https://api.openai.com/v1" },
        apiKey = decryptedKey.orEmpty(),
        apiKeyNeedsReentry = apiKeyNeedsReentry,
        providerConfigNeedsReentry = providerConfigNeedsReentry
    )

    private fun ProviderEntity.oauthStateNeedsReentry(authType: ProviderAuthType, decryptedOAuthState: String?): Boolean =
        authType == ProviderAuthType.OAUTH2 && oauthState?.startsWith("enc1:") == true && decryptedOAuthState == null

    /** True when an encrypted headers, body or model field could not be decrypted with the current key. */
    private fun ProviderEntity.providerConfigNeedsReentry(
        decryptedHeaders: String?,
        decryptedBody: String?,
        decryptedModels: String?
    ): Boolean {
        val headersLocked = customHeaders.startsWith("enc1:") && decryptedHeaders == null
        val bodyLocked = customBody?.startsWith("enc1:") == true && decryptedBody == null
        val modelsLocked = modelsJson.startsWith("enc1:") && decryptedModels == null
        return headersLocked || bodyLocked || modelsLocked
    }

    private fun Provider.toEntity() = ProviderEntity(
        id = id,
        name = name,
        type = type.name,
        baseUrl = baseUrl,
        apiKey = com.ariai.app.util.KeyVault.encrypt(apiKey),
        enabled = enabled,
        customHeaders = com.ariai.app.util.KeyVault.encrypt(
            try { Converters().fromStringMap(customHeaders) } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) { com.ariai.app.util.AppLog.warn(e, "custom headers serialize"); "" }
        ),
        customBody = customBody?.let(com.ariai.app.util.KeyVault::encrypt),
        createdAt = createdAt,
        modelsJson = com.ariai.app.util.KeyVault.encrypt(com.ariai.app.data.models.modelsToJson(models)),
        authType = authType.name,
        oauthAuthorizationEndpoint = oauthConfig?.normalized()?.authorizationEndpoint,
        oauthTokenEndpoint = oauthConfig?.normalized()?.tokenEndpoint,
        oauthClientId = oauthConfig?.normalized()?.clientId,
        oauthScopes = oauthConfig?.normalized()?.scopes,
        oauthRedirectUri = oauthConfig?.normalized()?.redirectUri,
        oauthState = oauthStateJson?.takeIf(String::isNotBlank)?.let(com.ariai.app.util.KeyVault::encrypt)
    )

    private fun ChatEntity.toModel() = Chat(
        id = id,
        title = title,
        createdAt = createdAt,
        updatedAt = updatedAt,
        providerId = providerId,
        modelId = modelId,
        agentId = agentId,
        systemPrompt = systemPrompt,
        temperature = temperature,
        topP = topP,
        folder = folder,
        isPinned = isPinned,
        isArchived = isArchived,
        memoryEnabled = memoryEnabled
    )

    private fun Chat.toEntity() = ChatEntity(
        id = id,
        title = title,
        createdAt = createdAt,
        updatedAt = updatedAt,
        providerId = providerId,
        modelId = modelId,
        agentId = agentId,
        systemPrompt = systemPrompt,
        temperature = temperature,
        topP = topP,
        folder = folder,
        isPinned = isPinned,
        isArchived = isArchived,
        memoryEnabled = memoryEnabled
    )

    /** Writes attachment data to its own storage area; failures must not silently drop the bytes. */
    private fun Attachment.persisted(onFileSaved: (java.io.File) -> Unit): Attachment {
        val data = base64Data ?: return this
        val bytes = android.util.Base64.decode(data, android.util.Base64.DEFAULT)
        val file = ImageStore.saveAttachment(bytes, mimeType, type)
        onFileSaved(file)
        return copy(uri = file.absolutePath, base64Data = null)
    }

    private fun MessageEntity.storagePaths(): Set<String> = buildSet {
        imagePath?.let { add(it) }
        parseAttachments(attachmentsJson).forEach { attachment ->
            attachment.uri?.let { add(it) }
        }
    }

    /** Loads the bytes of a stored attachment so a model can receive it. */
    private fun Attachment.hydrated(): Attachment {
        if (base64Data != null || uri == null) return this
        return try {
            val bytes = java.io.File(uri).readBytes()
            copy(base64Data = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) {
            com.ariai.app.util.AppLog.warn(e, "attachment hydrate")
            this
        }
    }

    private fun parseAttachments(json: String): List<Attachment> = try {
        val array = org.json.JSONArray(json)
        (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            Attachment(
                id = o.getString("id"),
                type = AttachmentType.valueOf(o.getString("type")),
                name = o.getString("name"),
                uri = o.optString("uri").ifBlank { null },
                mimeType = o.optString("mimeType"),
                textContent = o.optString("textContent").ifBlank { null }
            )
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) {
        com.ariai.app.util.AppLog.warn(e, "attachments parse")
        emptyList()
    }

    private fun List<Attachment>.toJson(): String {
        val array = org.json.JSONArray()
        forEach { a ->
            array.put(org.json.JSONObject().apply {
                put("id", a.id)
                put("type", a.type.name)
                put("name", a.name)
                put("uri", a.uri ?: "")
                put("mimeType", a.mimeType)
                put("textContent", a.textContent ?: "")
            })
        }
        return array.toString()
    }

    private fun MessageEntity.toModel() = try {
        ChatMessage(
            id = id,
            chatId = chatId,
            role = role.toEnumOr(MessageRole.USER),
            content = content,
            timestamp = timestamp,
            status = status.toEnumOr(MessageStatus.SENT),
            modelId = modelId,
            providerId = providerId,
            parentId = parentId,
            branchChildren = if (branchChildren.isEmpty()) emptyList() else branchChildren.split("|||"),
            reasoning = reasoning,
            imagePath = imagePath,
            attachments = parseAttachments(attachmentsJson),
            usage = usageOrNull()
        )
    } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) {
        com.ariai.app.util.AppLog.warn(e, "message toModel")
        ChatMessage(id = id, chatId = chatId, role = MessageRole.USER, content = content, timestamp = timestamp)
    }

    /** Token usage is stored as three columns; a row with all zeros has no usage to show. */
    private fun MessageEntity.usageOrNull(): TokenUsage? =
        TokenUsage(promptTokens, completionTokens, totalTokens)
            .takeIf { it.promptTokens > 0 || it.completionTokens > 0 || it.totalTokens > 0 }

    private fun ChatMessage.toEntity() = MessageEntity(
        id = id,
        chatId = chatId,
        role = role.name,
        content = content,
        timestamp = timestamp,
        status = status.name,
        modelId = modelId,
        providerId = providerId,
        parentId = parentId,
        branchChildren = branchChildren.joinToString("|||"),
        reasoning = reasoning,
        imagePath = imagePath,
        attachmentsJson = attachments.toJson(),
        promptTokens = usage?.promptTokens ?: 0,
        completionTokens = usage?.completionTokens ?: 0,
        totalTokens = usage?.totalTokens ?: 0
    )

    private fun AgentEntity.toModel(): Agent {
        val storedTools = runCatching {
            val json = org.json.JSONArray(toolsJson)
            (0 until json.length()).mapNotNull { index ->
                runCatching { AgentTool.valueOf(json.getString(index)) }.getOrNull()
            }
        }.getOrDefault(emptyList())
        val storedVariables = runCatching {
            val json = org.json.JSONObject(promptVariablesJson)
            buildMap {
                val keys = json.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    put(key, json.optString(key))
                }
            }
        }.getOrDefault(emptyMap())
        val storedExamples = runCatching {
            val json = org.json.JSONArray(examplesJson)
            (0 until json.length()).mapNotNull { json.optString(it).takeIf(String::isNotBlank) }
        }.getOrDefault(emptyList())
        return Agent(
            id = id,
            name = name,
            description = description,
            systemPrompt = systemPrompt,
            avatar = avatar,
            modelId = modelId,
            providerId = providerId,
            temperature = temperature,
            topP = topP,
            tools = storedTools,
            promptVariables = storedVariables,
            examples = storedExamples,
            isBuiltIn = isBuiltIn,
            createdAt = createdAt
        )
    }

    private fun Agent.toEntity() = AgentEntity(
        id = id,
        name = name,
        description = description,
        systemPrompt = systemPrompt,
        avatar = avatar,
        modelId = modelId,
        providerId = providerId,
        temperature = temperature,
        topP = topP,
        toolsJson = org.json.JSONArray(tools.map { it.name }).toString(),
        promptVariablesJson = org.json.JSONObject(promptVariables).toString(),
        examplesJson = org.json.JSONArray(examples).toString(),
        isBuiltIn = isBuiltIn,
        createdAt = createdAt
    )
}

/** A generated image or video on disk, and the chats that still reference it. */
data class GeneratedMediaItem(
    val path: String,
    val name: String,
    val bytes: Long,
    val chatIds: Set<String>
)

/** Parses a stored enum name, falling back when the name is unknown (e.g. written by a newer app version). */
private inline fun <reified T : Enum<T>> String.toEnumOr(default: T): T =
    runCatching { enumValueOf<T>(this) }.getOrDefault(default)
