package com.ariai.app.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.ariai.app.data.models.Agent
import com.ariai.app.data.models.Attachment
import com.ariai.app.data.models.SearchMode
import com.ariai.app.ui.theme.*
import com.ariai.app.util.tx

private val Accent: Color @Composable @ReadOnlyComposable get() = AriAccent
private val Ink: Color @Composable @ReadOnlyComposable get() = AriInk
private val Muted: Color @Composable @ReadOnlyComposable get() = AriMuted
private val PageBg: Color @Composable @ReadOnlyComposable get() = AriPaper

/** What the composer shows: draft text, attachments, mode and the current send state. */
internal data class ChatComposerState(
    val pending: List<Attachment>,
    val inputText: String,
    val chatMode: ChatMode,
    val selectedModelReady: Boolean,
    val isStreaming: Boolean,
    val isSending: Boolean,
    val searchMode: SearchMode,
    val listening: Boolean,
    val activeAgent: Agent?
)

/** Actions the composer can trigger. */
internal data class ChatComposerCallbacks(
    val onRemoveAttachment: (String) -> Unit,
    val onInputTextChange: (String) -> Unit,
    val onExpand: () -> Unit,
    val onChatModeChange: (ChatMode) -> Unit,
    val onStopGeneration: () -> Unit,
    val onSend: () -> Unit,
    val onShowAttachments: () -> Unit,
    val onShowSearch: () -> Unit,
    val onToggleListening: () -> Unit
)

@Composable
internal fun ChatComposerBar(
    state: ChatComposerState,
    callbacks: ChatComposerCallbacks
) {
    val canSend = (state.inputText.isNotBlank() || state.pending.isNotEmpty()) &&
        state.selectedModelReady && !state.isStreaming && !state.isSending
    val sendButtonColor by animateColorAsState(
        targetValue = if (canSend) AriAccent else AriAccent.copy(alpha = 0.35f),
        animationSpec = tween(200, easing = FastOutSlowInEasing),
        label = "chat-send-background"
    )
    Column(
        modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        ComposerAttachmentRow(state.pending, callbacks.onRemoveAttachment)

        // Keep model selection above the conversation so it never crowds message entry.
        val composerShape = RoundedCornerShape(32.dp)
        Surface(
            shape = composerShape,
            color = AriCard,
            shadowElevation = 2.dp,
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(tween(220, easing = FastOutSlowInEasing))
                .border(1.dp, AriLine.copy(alpha = 0.9f), composerShape)
                .testTag("chat-composer-container")
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                    .animateContentSize(tween(220, easing = FastOutSlowInEasing))
            ) {
                // Long messages get an expand button that opens a full-screen editor.
                if (state.inputText.length > 120 || state.inputText.contains('\n')) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        IconButton(onClick = callbacks.onExpand) {
                            Icon(
                                Icons.Default.OpenInFull,
                                contentDescription = tx("Expand message"),
                                tint = Ink.copy(alpha = 0.55f),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
                if (state.chatMode != ChatMode.TEXT) {
                    Row(modifier = Modifier.fillMaxWidth().padding(start = 8.dp, top = 4.dp)) {
                        ModeChip(mode = state.chatMode, onClose = { callbacks.onChatModeChange(ChatMode.TEXT) }, modifier = Modifier)
                    }
                }
                ComposerInputRow(state, callbacks, canSend, sendButtonColor)
                ComposerToolRow(state, callbacks)
            }
        }
    }
}

@Composable
private fun ComposerAttachmentRow(pending: List<Attachment>, onRemoveAttachment: (String) -> Unit) {
    if (pending.isEmpty()) return
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
    ) {
        items(pending, key = { it.id }) { attachment ->
            PendingChip(attachment) { onRemoveAttachment(attachment.id) }
        }
    }
}

@Composable
private fun ComposerInputRow(
    state: ChatComposerState,
    callbacks: ChatComposerCallbacks,
    canSend: Boolean,
    sendButtonColor: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Resolve paragraph direction from the input itself so Persian remains RTL
        // even when the app's interface language is English.
        TextField(
            value = state.inputText,
            onValueChange = callbacks.onInputTextChange,
            placeholder = {
                Text(
                    state.activeAgent?.name?.takeIf { it.isNotBlank() }?.let { "${tx("Message")} $it" }
                        ?: tx("Message AriAi"),
                    color = Muted
                )
            },
            textStyle = LocalTextStyle.current.copy(
                textAlign = TextAlign.Start,
                textDirection = TextDirection.ContentOrLtr
            ),
            modifier = Modifier.weight(1f).testTag("chat-composer"),
            maxLines = 12,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                disabledContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                cursorColor = Accent,
                focusedTextColor = Ink,
                unfocusedTextColor = Ink
            )
        )
        if (state.isStreaming || state.isSending) {
            ComposerStopButton(callbacks.onStopGeneration)
        } else {
            ComposerSendButton(canSend, sendButtonColor, callbacks.onSend)
        }
    }
}

/** Keeps a 48 dp tap target while drawing a smaller, rounded stop control. */
@Composable
private fun ComposerStopButton(onStop: () -> Unit) {
    Surface(
        onClick = { onStop() },
        modifier = Modifier.size(48.dp).testTag("chat-send-button"),
        shape = CircleShape,
        color = Color.Transparent,
        contentColor = AriPaper,
        shadowElevation = 0.dp,
        tonalElevation = 0.dp
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Surface(
                modifier = Modifier.size(32.dp).testTag("chat-send-button-visual"),
                shape = CircleShape,
                color = AriAccent,
                contentColor = AriPaper,
                shadowElevation = 0.dp,
                tonalElevation = 0.dp
            ) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Stop, contentDescription = tx("Stop"), modifier = Modifier.size(14.dp))
                }
            }
        }
    }
}

@Composable
private fun ComposerSendButton(canSend: Boolean, sendButtonColor: Color, onSend: () -> Unit) {
    Surface(
        onClick = { onSend() },
        enabled = canSend,
        modifier = Modifier.size(48.dp).testTag("chat-send-button"),
        shape = CircleShape,
        color = Color.Transparent,
        contentColor = AriPaper,
        shadowElevation = 0.dp,
        tonalElevation = 0.dp
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Surface(
                modifier = Modifier.size(32.dp).testTag("chat-send-button-visual"),
                shape = CircleShape,
                color = sendButtonColor,
                contentColor = AriPaper,
                shadowElevation = 0.dp,
                tonalElevation = 0.dp
            ) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.ArrowUpward,
                        contentDescription = tx("Send"),
                        tint = AriPaper,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ComposerToolRow(state: ChatComposerState, callbacks: ChatComposerCallbacks) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ComposerActionButton(ComposerActionSpec(Icons.Default.Add, tx("Add to message")), active = false) {
            callbacks.onShowAttachments()
        }
        Spacer(Modifier.width(4.dp))
        ComposerActionButton(
            ComposerActionSpec(Icons.Default.Search, tx("Web search"), stateful = true),
            active = state.searchMode != SearchMode.OFF
        ) {
            callbacks.onShowSearch()
        }
        Spacer(Modifier.width(4.dp))
        ComposerActionButton(
            ComposerActionSpec(
                icon = if (state.listening) Icons.Default.Stop else Icons.Default.Mic,
                description = if (state.listening) tx("Stop listening") else tx("Voice input"),
                stateful = true,
                activeStateDescription = tx("Listening…")
            ),
            active = state.listening
        ) {
            callbacks.onToggleListening()
        }
        if (state.listening) {
            Spacer(Modifier.width(6.dp))
            ListeningIndicator()
        }
        Spacer(Modifier.weight(1f))
    }
}
