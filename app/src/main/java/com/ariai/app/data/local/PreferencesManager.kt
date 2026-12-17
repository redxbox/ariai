package com.ariai.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import com.ariai.app.data.models.McpServerAuthCipherCodec
import com.ariai.app.data.models.McpServerCodec
import com.ariai.app.data.models.McpAuthType
import com.ariai.app.data.models.McpServerItem
import com.ariai.app.data.models.OAuth2Config
import com.ariai.app.data.models.sameSettingsAs
import com.ariai.app.util.KeyVault
import kotlinx.coroutines.flow.first
import org.json.JSONObject

val Context.dataStore by preferencesDataStore(name = "ariai_prefs")

class PreferencesManager(
    context: Context,
    private val dataStore: DataStore<Preferences> = context.dataStore
) {
    
    companion object {
        val LANGUAGE = stringPreferencesKey("language")
        val THEME = stringPreferencesKey("theme") // light, dark, system
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val DEFAULT_PROVIDER_ID = stringPreferencesKey("default_provider_id")
        val DEFAULT_MODEL_ID = stringPreferencesKey("default_model_id")
        val SEARCH_PROVIDER = stringPreferencesKey("search_provider")
        val SEARCH_PROVIDER_BRAVE_DEFAULT_MIGRATED = booleanPreferencesKey("search_provider_brave_default_migrated")
        val SEARCH_API_KEY = stringPreferencesKey("search_api_key")
        val TAVILY_API_KEY = stringPreferencesKey("tavily_api_key")
        val BRAVE_API_KEY = stringPreferencesKey("brave_api_key")
        val EXA_API_KEY = stringPreferencesKey("exa_api_key")
        val SERPER_API_KEY = stringPreferencesKey("serper_api_key")
        val MCP_SERVERS = stringPreferencesKey("mcp_servers")
        val MCP_SERVER_AUTH = stringPreferencesKey("mcp_server_auth")
        private val OAUTH_PENDING_AUTHORIZATIONS = stringPreferencesKey("oauth_pending_authorizations")
        private const val MAX_PENDING_OAUTH_FLOWS = 4
        private const val MAX_PENDING_OAUTH_JSON_LENGTH = 12_000
        val STREAM_RESPONSE = booleanPreferencesKey("stream_response")
        val CRASH_REPORTS = booleanPreferencesKey("crash_reports")
        val BIOMETRIC_LOCK_ENABLED = booleanPreferencesKey("biometric_lock_enabled")
        val SHOW_REASONING = booleanPreferencesKey("show_reasoning")
        val MEMORY_ENABLED = booleanPreferencesKey("memory_enabled")
        val AUTO_TITLE = booleanPreferencesKey("auto_title")
        val FONT_SIZE = intPreferencesKey("font_size")
        val FIRST_LAUNCH = booleanPreferencesKey("first_launch")
        val FIRST_KEY_HANDLED = booleanPreferencesKey("first_key_handled")
        val REASONING_LEVEL = stringPreferencesKey("reasoning_level")
        val SEARCH_MODE = stringPreferencesKey("search_mode")
        val FAVORITE_MODELS = stringSetPreferencesKey("favorite_models")
    }

    val languageFlow: Flow<String> = dataStore.data.map { it[LANGUAGE] ?: "en" }
    val themeFlow: Flow<String> = dataStore.data.map { it[THEME] ?: "system" }
    val dynamicColorFlow: Flow<Boolean> = dataStore.data.map { it[DYNAMIC_COLOR] ?: false }
    val defaultProviderFlow: Flow<String?> = dataStore.data.map { it[DEFAULT_PROVIDER_ID] }
    val defaultModelFlow: Flow<String?> = dataStore.data.map { it[DEFAULT_MODEL_ID] }
    val streamResponseFlow: Flow<Boolean> = dataStore.data.map { it[STREAM_RESPONSE] ?: true }
    val crashReportsFlow: Flow<Boolean> = dataStore.data.map { it[CRASH_REPORTS] ?: false }
    val biometricLockEnabledFlow: Flow<Boolean> = dataStore.data.map { it[BIOMETRIC_LOCK_ENABLED] ?: false }
    val memoryEnabledFlow: Flow<Boolean> = dataStore.data.map { it[MEMORY_ENABLED] ?: true }
    val fontSizeFlow: Flow<Int> = dataStore.data.map { it[FONT_SIZE] ?: 15 }
    val firstLaunchFlow: Flow<Boolean> = dataStore.data.map { it[FIRST_LAUNCH] ?: true }
    val reasoningLevelFlow: Flow<String?> = dataStore.data.map { it[REASONING_LEVEL] }
    val searchModeFlow: Flow<String?> = dataStore.data.map { it[SEARCH_MODE] }
    val searchProviderFlow: Flow<String?> = dataStore.data.map { it[SEARCH_PROVIDER] }
    val favoriteModelsFlow: Flow<Set<String>> = dataStore.data.map { it[FAVORITE_MODELS] ?: emptySet() }

    val searchKeysFlow: Flow<Map<String, String>> = dataStore.data.map { prefs ->
        mapOf(
            "tavily" to KeyVault.decrypt(prefs[TAVILY_API_KEY] ?: ""),
            "brave" to KeyVault.decrypt(prefs[BRAVE_API_KEY] ?: ""),
            "exa" to KeyVault.decrypt(prefs[EXA_API_KEY] ?: ""),
            "serper" to KeyVault.decrypt(prefs[SERPER_API_KEY] ?: "")
        )
    }
    val mcpServersFlow: Flow<List<McpServerItem>> = dataStore.data.map { prefs ->
        val servers = McpServerCodec.decode(prefs[MCP_SERVERS])
        val encryptedSecrets = McpServerAuthCipherCodec.decode(prefs[MCP_SERVER_AUTH])
        servers.map { server ->
            val secret = encryptedSecrets[server.id]?.let(KeyVault::decryptOrNull)
            server.copy(authSecret = secret)
        }
    }

    /** Atomically persists MCP metadata and per-server credentials encrypted by Android Keystore. */
    suspend fun updateMcpServers(transform: (List<McpServerItem>) -> List<McpServerItem>) {
        dataStore.edit { prefs ->
            val encryptedSecrets = McpServerAuthCipherCodec.decode(prefs[MCP_SERVER_AUTH])
            val current = McpServerCodec.decode(prefs[MCP_SERVERS]).map { server ->
                val secret = encryptedSecrets[server.id]?.let(KeyVault::decryptOrNull)
                server.copy(authSecret = secret)
            }
            val updated = runCatching { transform(current) }.getOrDefault(current)
            prefs[MCP_SERVERS] = McpServerCodec.encode(updated)
            val updatedCiphertexts = buildMap {
                updated.take(50).forEach { server ->
                    if (server.authType == McpAuthType.NONE || server.clearAuthSecret) return@forEach
                    val secret = server.authSecret?.takeIf(String::isNotBlank)
                    val ciphertext = if (secret != null) KeyVault.encrypt(secret) else encryptedSecrets[server.id]
                    ciphertext?.let { put(server.id, it) }
                }
            }
            if (updatedCiphertexts.isEmpty()) {
                prefs.remove(MCP_SERVER_AUTH)
            } else {
                prefs[MCP_SERVER_AUTH] = McpServerAuthCipherCodec.encode(updatedCiphertexts)
            }
        }
    }

    suspend fun getMcpOAuthState(serverId: String): String? =
        mcpServersFlow.first().firstOrNull { it.id == serverId && it.authType == McpAuthType.OAUTH2 }?.authSecret

    /** Replaces the OAuth state only if the saved MCP config and previous token state still match. */
    suspend fun updateMcpOAuthStateIfUnchanged(
        serverId: String,
        config: OAuth2Config,
        resourceUri: String,
        expectedState: String,
        replacementState: String
    ): Boolean = updateMcpOAuthState(serverId, config, resourceUri, expectedState, replacementState)

    /** Commits a newly authorized MCP state only when the current server still has the same config. */
    suspend fun replaceMcpOAuthStateForAuthorization(
        serverId: String,
        config: OAuth2Config,
        resourceUri: String,
        state: String
    ): Boolean = updateMcpOAuthState(
        serverId, config, resourceUri, expectedState = null, replacementState = state
    )

    private suspend fun updateMcpOAuthState(
        serverId: String,
        config: OAuth2Config,
        resourceUri: String,
        expectedState: String?,
        replacementState: String
    ): Boolean {
        var updated = false
        dataStore.edit { prefs ->
            val servers = McpServerCodec.decode(prefs[MCP_SERVERS])
            val server = servers.firstOrNull {
                it.id == serverId && it.authType == McpAuthType.OAUTH2 &&
                    it.oauthConfig.sameSettingsAs(config) && it.url == resourceUri.trim()
            } ?: return@edit
            val ciphertexts = McpServerAuthCipherCodec.decode(prefs[MCP_SERVER_AUTH])
            val storedState = ciphertexts[serverId]?.let(KeyVault::decryptOrNull)
            if (expectedState != null && storedState != expectedState) return@edit
            val ciphertext = KeyVault.encrypt(replacementState)
            val updatedCiphertexts = ciphertexts + (serverId to ciphertext)
            prefs[MCP_SERVERS] = McpServerCodec.encode(servers.map { current ->
                if (current.id == server.id) current.copy(authSecret = null) else current
            })
            prefs[MCP_SERVER_AUTH] = McpServerAuthCipherCodec.encode(updatedCiphertexts)
            updated = true
        }
        return updated
    }

    suspend fun addPendingOAuthAuthorization(transactionId: String, json: String) {
        require(transactionId.isNotBlank() && transactionId.length <= 64)
        require(json.length <= MAX_PENDING_OAUTH_JSON_LENGTH)
        dataStore.edit { prefs ->
            val stored = prefs[OAUTH_PENDING_AUTHORIZATIONS]?.let(KeyVault::decryptOrNull)
            val pending = runCatching { JSONObject(stored.orEmpty()) }.getOrDefault(JSONObject())
            pending.put(transactionId, json)
            while (pending.length() > MAX_PENDING_OAUTH_FLOWS) {
                val keys = pending.keys()
                if (!keys.hasNext()) break
                pending.remove(keys.next())
            }
            prefs[OAUTH_PENDING_AUTHORIZATIONS] = KeyVault.encrypt(pending.toString())
        }
    }

    suspend fun getPendingOAuthAuthorization(transactionId: String): String? =
        dataStore.data.first()[OAUTH_PENDING_AUTHORIZATIONS]
            ?.let(KeyVault::decryptOrNull)
            ?.let { runCatching { JSONObject(it).optString(transactionId).takeIf(String::isNotBlank) }.getOrNull() }

    suspend fun removePendingOAuthAuthorization(transactionId: String) {
        dataStore.edit { prefs ->
            val stored = prefs[OAUTH_PENDING_AUTHORIZATIONS]?.let(KeyVault::decryptOrNull)
            val pending = runCatching { JSONObject(stored.orEmpty()) }.getOrDefault(JSONObject())
            pending.remove(transactionId)
            if (pending.length() == 0) prefs.remove(OAUTH_PENDING_AUTHORIZATIONS)
            else prefs[OAUTH_PENDING_AUTHORIZATIONS] = KeyVault.encrypt(pending.toString())
        }
    }

    suspend fun setLanguage(lang: String) {
        dataStore.edit { it[LANGUAGE] = lang }
    }

    suspend fun setTheme(theme: String) {
        dataStore.edit { it[THEME] = theme }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        dataStore.edit { it[DYNAMIC_COLOR] = enabled }
    }

    suspend fun setDefaultProvider(id: String) {
        dataStore.edit { it[DEFAULT_PROVIDER_ID] = id }
    }

    suspend fun setDefaultModel(id: String) {
        dataStore.edit { it[DEFAULT_MODEL_ID] = id }
    }

    suspend fun setSearchApiKey(provider: String, key: String) {
        val normalizedProvider = provider.trim().lowercase()
        val prefKey = when (normalizedProvider) {
            "tavily" -> TAVILY_API_KEY
            "brave" -> BRAVE_API_KEY
            "exa" -> EXA_API_KEY
            "serper" -> SERPER_API_KEY
            else -> SEARCH_API_KEY
        }
        val trimmed = key.trim()
        dataStore.edit { prefs ->
            prefs[prefKey] = KeyVault.encrypt(trimmed)
            if (trimmed.isNotBlank() && normalizedProvider in setOf("tavily", "brave", "exa", "serper") &&
                prefs[SEARCH_PROVIDER].isNullOrBlank()
            ) {
                prefs[SEARCH_PROVIDER] = normalizedProvider
            }
        }
    }

    suspend fun setSearchProvider(provider: String) {
        val normalized = provider.trim().lowercase()
        if (normalized in setOf("bing", "brave")) {
            dataStore.edit { it[SEARCH_PROVIDER] = normalized }
        }
    }

    /** Moves the old implicit Bing default to Brave once, while preserving future explicit choices. */
    suspend fun migrateLocalSearchDefaultToBrave() {
        dataStore.edit { prefs ->
            if (prefs[SEARCH_PROVIDER_BRAVE_DEFAULT_MIGRATED] != true) {
                if (prefs[SEARCH_PROVIDER].isNullOrBlank()) {
                    prefs[SEARCH_PROVIDER] = "brave"
                }
                prefs[SEARCH_PROVIDER_BRAVE_DEFAULT_MIGRATED] = true
            }
        }
    }

    /** Encrypts legacy plain-text keys in place; already-encrypted values are left untouched. */
    suspend fun migrateSearchKeysToEncrypted() {
        dataStore.edit { prefs ->
            listOf(TAVILY_API_KEY, BRAVE_API_KEY, EXA_API_KEY, SERPER_API_KEY, SEARCH_API_KEY).forEach { key ->
                val raw = prefs[key] ?: return@forEach
                if (raw.isNotBlank() && !raw.startsWith("enc1:")) {
                    runCatching { KeyVault.encrypt(raw) }
                        .onSuccess { prefs[key] = it }
                        .onFailure { com.ariai.app.util.AppLog.warn(it, "search key migration") }
                }
            }
        }
    }

    suspend fun setFirstLaunchDone() {
        dataStore.edit { it[FIRST_LAUNCH] = false }
    }

    /** True once the first API key has been handled (its automatic model pick happened or was skipped). */
    suspend fun isFirstKeyHandled(): Boolean = dataStore.data.map { it[FIRST_KEY_HANDLED] ?: false }.first()

    suspend fun markFirstKeyHandled() {
        dataStore.edit { it[FIRST_KEY_HANDLED] = true }
    }

    suspend fun setDefaultSelection(providerId: String, modelId: String) {
        dataStore.edit {
            it[DEFAULT_PROVIDER_ID] = providerId
            it[DEFAULT_MODEL_ID] = modelId
        }
    }

    suspend fun setStreamResponse(enabled: Boolean) {
        dataStore.edit { it[STREAM_RESPONSE] = enabled }
    }

    suspend fun setCrashReports(enabled: Boolean) {
        dataStore.edit { it[CRASH_REPORTS] = enabled }
    }

    suspend fun setBiometricLockEnabled(enabled: Boolean) {
        dataStore.edit { it[BIOMETRIC_LOCK_ENABLED] = enabled }
    }

    suspend fun setFontSize(size: Int) {
        dataStore.edit { it[FONT_SIZE] = size }
    }

    suspend fun setReasoningLevel(name: String) {
        dataStore.edit { it[REASONING_LEVEL] = name }
    }

    suspend fun setSearchMode(name: String) {
        dataStore.edit { it[SEARCH_MODE] = name }
    }

    suspend fun toggleFavoriteModel(key: String) {
        dataStore.edit { prefs ->
            val current = prefs[FAVORITE_MODELS] ?: emptySet()
            prefs[FAVORITE_MODELS] = if (key in current) current - key else current + key
        }
    }
}
