package com.ariai.app.ui.screens

import com.ariai.app.data.models.Chat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentHashMap

/**
 * Owns the short-lived state between creating a chat and Room publishing its row.
 * Sends wait on the same gate, while snapshots can still use the pending record.
 */
internal class ChatCreationStore(
    private val saveChat: suspend (Chat) -> Boolean,
    private val getChatById: suspend (String) -> Chat?,
    private val warn: (Throwable, String) -> Unit
) {
    private val pendingRecords = ConcurrentHashMap<String, Chat>()
    private val persistenceGate = ChatPersistenceGate()

    fun putPending(chat: Chat) {
        pendingRecords[chat.id] = chat
    }

    fun begin(chatId: String): CompletableDeferred<Boolean> = persistenceGate.begin(chatId)

    suspend fun await(chatId: String): Boolean = persistenceGate.await(chatId)

    fun snapshot(chatId: String, persistedChats: List<Chat>): Chat? =
        chatSnapshotForId(chatId, persistedChats, pendingRecords)

    fun discardPersisted(persistedIds: Set<String>) {
        pendingRecords.keys.removeAll(persistedIds)
    }

    suspend fun delete(chatId: String) {
        pendingRecords.remove(chatId)
        // A first save may still be in flight. Delete only after it completes so the insert
        // cannot race behind the delete and resurrect the chat.
        persistenceGate.await(chatId)
        persistenceGate.forget(chatId)
    }

    suspend fun persist(chat: Chat, ticket: CompletableDeferred<Boolean>) {
        try {
            val saved = saveChat(chat)
            val persisted = saved && getChatById(chat.id) != null
            if (saved && !persisted) {
                warn(
                    IllegalStateException("New chat row was not readable after save: chatId=${chat.id}"),
                    "create chat"
                )
            }
            persistenceGate.complete(chat.id, ticket, persisted)
            if (!persisted) pendingRecords.remove(chat.id)
        } catch (cancelled: CancellationException) {
            pendingRecords.remove(chat.id)
            persistenceGate.complete(chat.id, ticket, saved = false)
            throw cancelled
        } catch (error: Exception) {
            pendingRecords.remove(chat.id)
            warn(error, "create chat")
            persistenceGate.complete(chat.id, ticket, saved = false)
        }
    }
}
