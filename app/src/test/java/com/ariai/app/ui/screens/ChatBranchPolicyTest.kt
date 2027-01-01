package com.ariai.app.ui.screens

import com.ariai.app.data.models.ChatMessage
import com.ariai.app.data.models.MessageRole
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatBranchPolicyTest {
    @Test
    fun `manual branch remaps copied ids and preserves external parents`() {
        val root = ChatMessage(
            id = "root",
            chatId = "old-chat",
            role = MessageRole.USER,
            content = "question",
            parentId = "external-parent",
            branchChildren = listOf("target", "external-child", "target")
        )
        val target = ChatMessage(
            id = "target",
            chatId = "old-chat",
            role = MessageRole.ASSISTANT,
            content = "answer",
            parentId = "root",
            branchChildren = listOf("old-sibling")
        )

        val result = copyManualBranchMessages(
            sourceMessages = listOf(root, target),
            sourceTarget = target,
            newChatId = "new-chat",
            newIds = mapOf("root" to "new-root", "target" to "new-target")
        )

        assertEquals("new-target", result.targetId)
        assertEquals(listOf("old-sibling", "new-target"), result.siblingIds)
        assertEquals(listOf("new-root", "new-target"), result.messages.map { it.id })
        assertEquals(listOf("new-chat", "new-chat"), result.messages.map { it.chatId })
        assertEquals("external-parent", result.messages[0].parentId)
        assertEquals("new-root", result.messages[1].parentId)
        assertEquals(listOf("new-target", "external-child"), result.messages[0].branchChildren)
        assertEquals(listOf("old-sibling"), result.messages[1].branchChildren)
        assertEquals(listOf("question", "answer"), result.messages.map { it.content })
    }

    @Test
    fun `manual branch keeps stable sibling order and removes only the copied target`() {
        val target = ChatMessage(
            id = "target",
            chatId = "old-chat",
            role = MessageRole.ASSISTANT,
            content = "answer",
            branchChildren = listOf("branch-b", "branch-a", "branch-b", "target")
        )

        val result = copyManualBranchMessages(
            sourceMessages = listOf(target),
            sourceTarget = target,
            newChatId = "new-chat",
            newIds = mapOf("target" to "new-target")
        )

        assertEquals(listOf("branch-b", "branch-a", "new-target"), result.siblingIds)
        assertEquals(listOf("branch-b", "branch-a"), result.messages.single().branchChildren)
    }

    @Test
    fun `manual branch does not mutate the source messages`() {
        val target = ChatMessage(
            id = "target",
            chatId = "old-chat",
            role = MessageRole.USER,
            content = "question",
            branchChildren = listOf("old-sibling")
        )

        val result = copyManualBranchMessages(
            sourceMessages = listOf(target),
            sourceTarget = target,
            newChatId = "new-chat",
            newIds = mapOf("target" to "new-target")
        )

        assertEquals("old-chat", target.chatId)
        assertEquals("target", target.id)
        assertEquals(listOf("old-sibling"), target.branchChildren)
        assertEquals("new-chat", result.messages.single().chatId)
        assertEquals("new-target", result.messages.single().id)
    }
}
