package com.ariai.app.data.remote

internal enum class OAuthOwnerType { PROVIDER, MCP_SERVER }

/** The provider or MCP resource whose saved OAuth state is being accessed. */
internal data class OAuthOwner(
    val type: OAuthOwnerType,
    val id: String,
    val resourceUri: String
) {
    fun binding(): String = oauthStateBinding(type, id, resourceUri)

    fun lockKey(): String {
        return when (type) {
            OAuthOwnerType.PROVIDER -> "provider:$id"
            OAuthOwnerType.MCP_SERVER -> "mcp:$id"
        }
    }
}

internal fun oauthStateBinding(ownerType: OAuthOwnerType, ownerId: String, resourceUri: String): String =
    listOf(ownerType.name, ownerId, resourceUri.trim()).joinToString("\u0000")
