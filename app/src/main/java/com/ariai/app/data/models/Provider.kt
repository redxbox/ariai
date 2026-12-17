package com.ariai.app.data.models

import android.os.Parcelable
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

@Serializable
enum class ProviderType {
    OPENAI,
    GEMINI,
    ANTHROPIC,
    OPENAI_COMPATIBLE,
    OLLAMA,
    CUSTOM
}

@Serializable
enum class ProviderAuthType {
    API_KEY,
    OAUTH2
}

@Serializable
@Parcelize
data class Provider(
    val id: String = java.util.UUID.randomUUID().toString(),
    val name: String,
    val type: ProviderType = ProviderType.OPENAI_COMPATIBLE,
    val baseUrl: String,
    /** Credentials stay in the encrypted persistence layer and are never emitted by JSON serialization. */
    @Transient val apiKey: String = "",
    /** Model settings are serialized through the encrypted repository codec, never this public DTO. */
    @Transient val models: List<AIModel> = emptyList(),
    val enabled: Boolean = true,
    @Transient val customHeaders: Map<String, String> = emptyMap(),
    @Transient val customBody: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    /** True when encrypted key data exists but Android Keystore could not unlock it. */
    val apiKeyNeedsReentry: Boolean = false,
    /** True when encrypted custom headers/body/model settings cannot be opened; re-save these settings. */
    val providerConfigNeedsReentry: Boolean = false,
    val authType: ProviderAuthType = ProviderAuthType.API_KEY,
    val oauthConfig: OAuth2Config? = null,
    /** Decrypted OAuth AuthState exists only in memory and is never emitted by JSON serialization. */
    @Transient val oauthStateJson: String? = null,
    val oauthStateNeedsReentry: Boolean = false
) : Parcelable

@Serializable
@Parcelize
data class AIModel(
    val id: String,
    val displayName: String,
    val providerId: String,
    val supportsVision: Boolean = false,
    val supportsFunctionCalling: Boolean = true,
    val supportsImageGen: Boolean = false,
    val contextWindow: Int = 8192,
    val isCustom: Boolean = false,
    /** Gemini built-in tools: "google_search", "url_context". */
    val builtInTools: List<String> = emptyList(),
    /** Extra HTTP headers are serialized by the encrypted provider-model repository codec only. */
    @Transient val headers: Map<String, String> = emptyMap(),
    /** Extra JSON is serialized by the encrypted provider-model repository codec only. */
    @Transient val customBody: String? = null,
    /** Model returns video (from provider metadata). */
    val supportsVideoGen: Boolean = false,
    /** Model returns audio (speech or music). */
    val supportsAudioGen: Boolean = false,
    /** Model returns text. False for image-only models. */
    val outputsText: Boolean = true,
    /** Model accepts audio input (from provider metadata: input_modalities). */
    val supportsAudioInput: Boolean = false,
    /** Model accepts video input (from provider metadata: input_modalities). */
    val supportsVideoInput: Boolean = false,
    /** The user edited this model's capabilities by hand; API refreshes must not overwrite them. */
    val capabilityOverridden: Boolean = false,
    /** Disabled models stay in the provider but are hidden from the chat model picker. */
    val enabled: Boolean = true,
    /** When false, no reasoning/thinking parameters are sent to this model. */
    val supportsReasoning: Boolean = true,
    /** Send chat through the OpenAI Response API (`/responses`) instead of Chat Completions. */
    val useResponseApi: Boolean = false,
    /** Send earlier replies' reasoning text back to this model (OpenAI-compatible chat only). */
    val includeHistoryReasoning: Boolean = false
) : Parcelable

fun getDefaultModelsForType(type: ProviderType, providerId: String): List<AIModel> {
    return when (type) {
        ProviderType.OPENAI, ProviderType.OPENAI_COMPATIBLE -> listOf(
            AIModel("gpt-4o", "GPT-4o", providerId, true, true, false, 128000),
            AIModel("gpt-4o-mini", "GPT-4o Mini", providerId, true, true, false, 128000),
            AIModel("gpt-4-turbo", "GPT-4 Turbo", providerId, true, true, false, 128000),
            AIModel("o1-preview", "o1 Preview", providerId, false, false, false, 128000),
            AIModel("o1-mini", "o1 Mini", providerId, false, false, false, 128000),
            AIModel("dall-e-3", "DALL·E 3", providerId, false, false, true, 4000),
            AIModel("gpt-image-1", "GPT Image 1", providerId, false, false, true, 4000)
        )
        ProviderType.GEMINI -> listOf(
            AIModel("gemini-2.0-flash-exp", "Gemini 2.0 Flash", providerId, true, true, false, 1000000),
            AIModel("gemini-1.5-pro", "Gemini 1.5 Pro", providerId, true, true, false, 2000000),
            AIModel("gemini-1.5-flash", "Gemini 1.5 Flash", providerId, true, true, false, 1000000),
            AIModel("gemini-1.5-flash-8b", "Gemini 1.5 Flash 8B", providerId, true, true, false, 1000000),
            AIModel("imagen-3.0-generate-001", "Imagen 3", providerId, false, false, true, 8192)
        )
        ProviderType.ANTHROPIC -> listOf(
            AIModel("claude-3-5-sonnet-20241022", "Claude 3.5 Sonnet", providerId, true, true, false, 200000),
            AIModel("claude-3-5-haiku-20241022", "Claude 3.5 Haiku", providerId, true, true, false, 200000),
            AIModel("claude-3-opus-20240229", "Claude 3 Opus", providerId, true, true, false, 200000)
        )
        ProviderType.OLLAMA -> listOf(
            AIModel("llama3.2", "Llama 3.2", providerId, false, true, false, 128000),
            AIModel("qwen2.5", "Qwen 2.5", providerId, true, true, false, 128000),
            AIModel("mistral", "Mistral", providerId, false, true, false, 32000),
            AIModel("llava", "LLaVA Vision", providerId, true, false, false, 32000)
        )
        else -> emptyList()
    }
}
