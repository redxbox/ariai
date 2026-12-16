package com.ariai.app.ui.screens

import com.ariai.app.util.tx
import com.ariai.app.data.models.*
import com.ariai.app.data.remote.*

/** Output kind selected for a chat composer. */
enum class ChatMode { TEXT, IMAGE, VIDEO, AUDIO }

/** A model makes images if the provider flagged it or its name says so. */
fun isImageModel(model: com.ariai.app.data.models.AIModel): Boolean = model.supportsImageGen

/** Summary of older turns (if any) and the messages that still go to the model. */
internal fun activeContext(all: List<ChatMessage>): Pair<String?, List<ChatMessage>> {
    val idx = all.indexOfLast { it.role == MessageRole.SYSTEM }
    val summary = if (idx >= 0) all[idx].content else null
    val after = messagesForModelContext(all.drop(idx + 1))
    return summary to after
}

/** Characters left for the summary source. Every accepted piece of text spends from it. */
private class CharBudget(var remaining: Int) {
    val exhausted: Boolean get() = remaining <= 0

    /** Returns at most the remaining budget of [text], and charges what was returned. */
    fun take(text: String): String = text.take(remaining).also { remaining -= it.length }
}

internal fun summarySafeHistory(history: List<ChatMessage>): List<ChatMessage> {
    val budget = CharBudget(MAX_SUMMARY_SOURCE_CHARS)
    val newestFirst = history.asReversed().mapNotNull { message -> summarySafeMessage(message, budget) }
    return newestFirst.asReversed()
}

private fun summarySafeMessage(message: ChatMessage, budget: CharBudget): ChatMessage? {
    if (budget.exhausted) return null
    val content = budget.take(message.content)
    val textAttachments = textAttachmentsWithin(message.attachments, budget)
    val mediaNote = budget.take(omittedMediaNote(message.attachments))
    val safeContent = listOf(content, mediaNote).filter { it.isNotBlank() }.joinToString("\n")
    if (safeContent.isBlank() && textAttachments.isEmpty()) return null
    return message.copy(content = safeContent, attachments = textAttachments)
}

/** Text attachments that fit the budget, with media payloads stripped. */
private fun textAttachmentsWithin(attachments: List<Attachment>, budget: CharBudget): List<Attachment> {
    val textAttachments = mutableListOf<Attachment>()
    for (attachment in attachments) {
        val attachmentText = attachment.textContent ?: continue
        if (budget.exhausted) break
        val accepted = budget.take(attachmentText)
        if (accepted.isNotBlank()) {
            textAttachments += attachment.copy(textContent = accepted, base64Data = null, uri = null)
        }
    }
    return textAttachments
}

/** One line per image, video or audio attachment that the summary request cannot send. */
private fun omittedMediaNote(attachments: List<Attachment>): String =
    attachments.filter {
        it.type == AttachmentType.IMAGE || it.type == AttachmentType.VIDEO || it.type == AttachmentType.AUDIO
    }.joinToString(separator = "\n") { attachment ->
        "[A ${attachment.type.name.lowercase()} attachment named ${attachment.name} was omitted from this summary request.]"
    }

internal fun resolvePromptVariables(prompt: String, agent: Agent?, chat: Chat, modelName: String): String {
    val now = java.util.Date()
    val time = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault()).format(now)
    val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(now)
    val replacements = mapOf(
        "time" to time,
        "date" to date,
        "model" to modelName,
        "model_name" to modelName
    ) + agent?.promptVariables.orEmpty()
    return replacements.entries.sortedByDescending { it.key.length }.fold(prompt) { text, (key, value) ->
        if (key.isBlank()) text else text.replace("{{$key}}", value).replace("{$key}", value)
    }
}
