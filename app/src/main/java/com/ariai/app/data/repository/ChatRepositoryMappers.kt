package com.ariai.app.data.repository

import com.ariai.app.data.local.*
import com.ariai.app.data.models.*

// Mappers with safety
/** OAuth2 settings when every required endpoint, client id and scope list is present and valid. */
private fun ProviderEntity.oauthConfigOrNull(): OAuth2Config? {
    val incomplete = listOf(
        oauthAuthorizationEndpoint.isNullOrBlank(),
        oauthTokenEndpoint.isNullOrBlank(),
        oauthClientId.isNullOrBlank(),
        oauthScopes == null
    )
    if (incomplete.any { it }) return null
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
private fun ProviderEntity.providerTypeOrDefault(): ProviderType {
    return try {
        ProviderType.valueOf(type)
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        com.ariai.app.util.AppLog.warn(e, "provider type")
        ProviderType.OPENAI_COMPATIBLE
    }
}

private fun parseHeadersOrEmpty(decryptedHeaders: String?): Map<String, String> {
    return try {
        Converters().toStringMap(decryptedHeaders.orEmpty())
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        com.ariai.app.util.AppLog.warn(e, "custom headers parse")
        emptyMap()
    }
}

/** Stored model JSON, or "[]" when it is still encrypted and could not be decrypted. */
private fun ProviderEntity.safeModelsJson(decryptedModels: String?): String {
    return decryptedModels ?: if (modelsJson.startsWith("enc1:")) "[]" else modelsJson
}

/** Parses the stored models; a provider saved before model storage existed starts with the defaults. */
private fun ProviderEntity.modelsWithDefaults(json: String, providerType: ProviderType): List<AIModel> {
    return modelsFromJson(json).ifEmpty {
        if (json == "[]") getDefaultModelsForType(providerType, id) else emptyList()
    }
}

internal fun ProviderEntity.toModel(): Provider {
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
): Provider {
    return Provider(
        id = id,
        name = name.ifBlank { "Unknown" },
        type = ProviderType.OPENAI_COMPATIBLE,
        baseUrl = baseUrl.ifBlank { "https://api.openai.com/v1" },
        apiKey = decryptedKey.orEmpty(),
        apiKeyNeedsReentry = apiKeyNeedsReentry,
        providerConfigNeedsReentry = providerConfigNeedsReentry
    )
}

private fun ProviderEntity.oauthStateNeedsReentry(authType: ProviderAuthType, decryptedOAuthState: String?): Boolean {
    return authType == ProviderAuthType.OAUTH2 && oauthState?.startsWith("enc1:") == true && decryptedOAuthState == null
}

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

internal fun Provider.toEntity(): ProviderEntity {
    return ProviderEntity(
        id = id,
        name = name,
        type = type.name,
        baseUrl = baseUrl,
        apiKey = com.ariai.app.util.KeyVault.encrypt(apiKey),
        enabled = enabled,
        customHeaders = com.ariai.app.util.KeyVault.encrypt(serializeHeaders(customHeaders)),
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
}

private fun serializeHeaders(headers: Map<String, String>): String {
    return try {
        Converters().fromStringMap(headers)
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        com.ariai.app.util.AppLog.warn(e, "custom headers serialize")
        ""
    }
}

internal fun ChatEntity.toModel(): Chat {
    return Chat(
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
}

internal fun Chat.toEntity(): ChatEntity {
    return ChatEntity(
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
}

/** Writes attachment data to its own storage area; failures must not silently drop the bytes. */
internal fun Attachment.persisted(onFileSaved: (java.io.File) -> Unit): Attachment {
    val data = base64Data ?: return this
    val bytes = android.util.Base64.decode(data, android.util.Base64.DEFAULT)
    val file = ImageStore.saveAttachment(bytes, mimeType, type)
    onFileSaved(file)
    return copy(uri = file.absolutePath, base64Data = null)
}

internal fun MessageEntity.storagePaths(): Set<String> {
    return buildSet {
        imagePath?.let { add(it) }
        parseAttachments(attachmentsJson).forEach { attachment ->
            attachment.uri?.let { add(it) }
        }
    }
}

/** Loads the bytes of a stored attachment so a model can receive it. */
internal fun Attachment.hydrated(): Attachment {
    if (base64Data != null || uri == null) return this
    return try {
        val bytes = java.io.File(uri).readBytes()
        copy(base64Data = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
    } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) {
        com.ariai.app.util.AppLog.warn(e, "attachment hydrate")
        this
    }
}

private fun parseAttachments(json: String): List<Attachment> {
    return try {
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
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        com.ariai.app.util.AppLog.warn(e, "attachments parse")
        emptyList()
    }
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

internal fun MessageEntity.toModel(): ChatMessage {
    return try {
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
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        com.ariai.app.util.AppLog.warn(e, "message toModel")
        ChatMessage(id = id, chatId = chatId, role = MessageRole.USER, content = content, timestamp = timestamp)
    }
}

/** Token usage is stored as three columns; a row with all zeros has no usage to show. */
private fun MessageEntity.usageOrNull(): TokenUsage? {
    return TokenUsage(promptTokens, completionTokens, totalTokens)
        .takeIf { it.promptTokens > 0 || it.completionTokens > 0 || it.totalTokens > 0 }
}

internal fun ChatMessage.toEntity(): MessageEntity {
    return MessageEntity(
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
}

internal fun AgentEntity.toModel(): Agent {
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

internal fun Agent.toEntity(): AgentEntity {
    return AgentEntity(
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

/** Parses a stored enum name, falling back when the name is unknown (e.g. written by a newer app version). */
private inline fun <reified T : Enum<T>> String.toEnumOr(default: T): T {
    return runCatching { enumValueOf<T>(this) }.getOrDefault(default)
}
