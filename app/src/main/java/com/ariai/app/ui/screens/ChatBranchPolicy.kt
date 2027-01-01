package com.ariai.app.ui.screens

import com.ariai.app.data.models.ChatMessage

/** Copied messages and link metadata for a manual branch, before any persistence work starts. */
internal data class ManualBranchCopy(
    val messages: List<ChatMessage>,
    val targetId: String,
    val siblingIds: List<String>
)

/**
 * Remaps a manual branch's message graph without generating IDs, saving rows, or changing UI state.
 * Parents outside the copied prefix keep their original IDs; sibling-link ordering stays unchanged.
 */
internal fun copyManualBranchMessages(
    sourceMessages: List<ChatMessage>,
    sourceTarget: ChatMessage,
    newChatId: String,
    newIds: Map<String, String>
): ManualBranchCopy {
    val branchTargetId = newIds.getValue(sourceTarget.id)
    val siblingIds = linkedBranchSiblingIds(sourceTarget.id, sourceTarget.branchChildren, branchTargetId)
    val messages = sourceMessages.map { source ->
        val copiedId = newIds.getValue(source.id)
        val branchChildren = if (source.id == sourceTarget.id) {
            siblingIds.filterNot { it == copiedId }
        } else {
            source.branchChildren.map { newIds[it] ?: it }.distinct()
        }
        source.copy(
            id = copiedId,
            chatId = newChatId,
            parentId = source.parentId?.let { newIds[it] ?: it },
            branchChildren = branchChildren
        )
    }
    return ManualBranchCopy(messages, branchTargetId, siblingIds)
}
