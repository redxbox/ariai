package com.ariai.app.ui.screens

import com.ariai.app.data.models.Chat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatCreationStoreTest {
    private val chat = Chat(id = "new-chat", title = "New Chat")

    @Test
    fun successfulSaveKeepsSnapshotUntilRoomPublishesTheRow() = runBlocking {
        val store = store(save = { true }, read = { chat })
        store.putPending(chat)
        val ticket = store.begin(chat.id)

        store.persist(chat, ticket)

        assertTrue(store.await(chat.id))
        assertEquals(chat, store.snapshot(chat.id, emptyList()))
        store.discardPersisted(setOf(chat.id))
        assertNull(store.snapshot(chat.id, emptyList()))
    }

    @Test
    fun unreadableRowFailsTheGateAndRemovesPendingSnapshot() = runBlocking {
        val warnings = mutableListOf<Pair<Throwable, String>>()
        val store = ChatCreationStore(
            saveChat = { true },
            getChatById = { null },
            warn = { error, operation -> warnings += error to operation }
        )
        store.putPending(chat)
        val ticket = store.begin(chat.id)

        store.persist(chat, ticket)

        assertFalse(store.await(chat.id))
        assertNull(store.snapshot(chat.id, emptyList()))
        assertEquals("create chat", warnings.single().second)
        assertTrue(warnings.single().first is IllegalStateException)
    }

    @Test
    fun failedSaveBlocksMessagesUntilChatIsDeleted() = runBlocking {
        val store = store(save = { false }, read = { null })
        store.putPending(chat)
        val ticket = store.begin(chat.id)
        store.persist(chat, ticket)

        assertFalse(store.await(chat.id))
        store.delete(chat.id)
        assertTrue(store.await(chat.id))
    }

    @Test
    fun saveExceptionIsLoggedAndContained() = runBlocking {
        val failure = IllegalStateException("database unavailable")
        val warnings = mutableListOf<Pair<Throwable, String>>()
        val store = ChatCreationStore(
            saveChat = { throw failure },
            getChatById = { null },
            warn = { error, operation -> warnings += error to operation }
        )
        store.putPending(chat)
        val ticket = store.begin(chat.id)

        store.persist(chat, ticket)

        assertFalse(store.await(chat.id))
        assertNull(store.snapshot(chat.id, emptyList()))
        assertEquals(failure to "create chat", warnings.single())
    }

    @Test
    fun cancellationIsPropagatedAfterReleasingWaiters() = runBlocking {
        val store = store(save = { throw CancellationException("cancelled") }, read = { null })
        store.putPending(chat)
        val ticket = store.begin(chat.id)

        val failure = runCatching { store.persist(chat, ticket) }.exceptionOrNull()

        assertTrue(failure is CancellationException)
        assertFalse(store.await(chat.id))
        assertNull(store.snapshot(chat.id, emptyList()))
    }

    private fun store(
        save: suspend (Chat) -> Boolean,
        read: suspend (String) -> Chat?
    ) = ChatCreationStore(
        saveChat = save,
        getChatById = read,
        warn = { _, _ -> }
    )
}
