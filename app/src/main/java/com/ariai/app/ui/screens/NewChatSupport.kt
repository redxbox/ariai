package com.ariai.app.ui.screens

import com.ariai.app.util.tx
import com.ariai.app.util.promptTemplates
import com.ariai.app.util.UiLang
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import com.ariai.app.ui.theme.*
import com.ariai.app.ui.components.MenuIconBadge
import com.ariai.app.ui.components.MenuIconTone
import android.content.ClipData
import android.content.ContentValues
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import androidx.compose.foundation.Image
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import java.io.File
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.res.painterResource
import com.ariai.app.R
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.ariai.app.data.DocumentTextExtractor
import com.ariai.app.data.models.Attachment
import com.ariai.app.data.models.AttachmentType
import com.ariai.app.data.models.Agent
import com.ariai.app.data.models.AgentTool
import com.ariai.app.data.models.Chat
import com.ariai.app.data.models.ChatMessage
import com.ariai.app.data.models.MessageRole
import com.ariai.app.data.models.MessageStatus
import com.ariai.app.data.models.Provider
import com.ariai.app.data.models.ProviderType
import com.ariai.app.data.models.ReasoningLevel
import com.ariai.app.data.models.SearchMode
import com.ariai.app.data.remote.ChatGenerationState
import com.ariai.app.data.remote.ConnectionResult
import com.ariai.app.data.remote.ToolExecutionUpdate
import com.ariai.app.util.ReadResult
import com.ariai.app.util.bitmapAttachment
import com.ariai.app.util.readAttachment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Helpers for the new-chat screen: speech input, generation timing, status labels and progress stages.
 */
/** Builds the speech intent: Persian or English, with Android 14+ language switching. */
internal fun buildVoiceRecognitionIntent(): android.content.Intent {
    val preferredSpeechLanguage = if (
        UiLang.code == "fa" || java.util.Locale.getDefault().language == "fa"
    ) {
        "fa-IR"
    } else {
        "en-US"
    }
    return android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, preferredSpeechLanguage)

        // The UI can be English while the spoken language is Persian. Let Android 14+ switch
        // between both supported languages instead of forcing the recognizer to transcribe English.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val voiceLanguages = arrayListOf("fa-IR", "en-US")
            putExtra(android.speech.RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
            putStringArrayListExtra(
                android.speech.RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES,
                voiceLanguages
            )
            putExtra(
                android.speech.RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH,
                android.speech.RecognizerIntent.LANGUAGE_SWITCH_BALANCED
            )
            putStringArrayListExtra(
                android.speech.RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES,
                voiceLanguages
            )
        }
    }
}

/** Maps a SpeechRecognizer error code to the message shown to the user. */
internal fun voiceErrorReason(error: Int): String = when (error) {
    6, 7 -> "No speech was heard. Tap the mic and try again."
    1, 2, 4 -> "Voice input needs an internet connection on this device."
    8 -> "The speech recognizer is busy. Try again in a moment."
    9 -> "Microphone permission is needed for voice input."
    12, 13 -> "This speech language is not installed on this device."
    else -> "Voice input stopped. Try again."
}

/** Why the model cannot be used yet, or the hint to pick one. */
internal fun buildModelSetupMessage(
    providers: List<Provider>,
    requestedProvider: Provider?,
    currentProvider: Provider?
): String = when {
    providers.isEmpty() -> tx("Add your first AI provider to start chatting")
    requestedProvider != null && !requestedProvider.enabled -> tx("Selected provider is disabled. Choose another model.")
    currentProvider == null -> tx("No provider is enabled. Enable one to start chatting.")
    currentProvider?.models?.isEmpty() == true -> tx("No models available. Manage providers to fetch models.")
    else -> tx("Tap to choose a model")
}

/** The tool name currently running, or null when no tool is active. */
internal fun toolStatusLabel(state: ChatGenerationState, activeToolUpdate: ToolExecutionUpdate?): String? = when (state) {
    is ChatGenerationState.ToolCalling -> "${tx(activeToolUpdate?.label ?: state.toolName)} · ${tx("Calling tool")}"
    is ChatGenerationState.ToolExecuting -> "${tx(activeToolUpdate?.label ?: state.toolName)} · ${tx("Executing")}"
    else -> activeToolUpdate?.let { tx(it.label) }
}

/** Progress steps shown while a reply is being generated. */
internal fun waitingStagesFor(replyStarted: Boolean, latestUserHasAttachments: Boolean): List<GenerationStage> = buildList {
    add(GenerationStage(tx("Sending your message"), GenerationStageState.DONE))
    if (latestUserHasAttachments) add(GenerationStage(tx("Reading attachments"), GenerationStageState.DONE))
    add(
        GenerationStage(
            tx("Waiting for the model"),
            if (replyStarted) GenerationStageState.DONE else GenerationStageState.ACTIVE
        )
    )
    add(
        GenerationStage(
            tx("Writing the reply"),
            if (replyStarted) GenerationStageState.ACTIVE else GenerationStageState.PENDING
        )
    )
}

/** Mutable timing values read by the chat UI: when the current generation started and how long each run took. */
internal class GenerationTiming {
    var startedAtMs by mutableStateOf<Long?>(null)
    var elapsedSeconds by mutableStateOf(0L)
    var completedSeconds by mutableStateOf<Long?>(null)
    var chatId by mutableStateOf<String?>(null)
}

/** Keeps [GenerationTiming] in step with generation start and stop, and resets it when the chat changes. */
@Composable
internal fun rememberGenerationTiming(generationActive: Boolean, screenChatId: String?): GenerationTiming {
    val timing = remember { GenerationTiming().apply { chatId = screenChatId } }
    LaunchedEffect(generationActive) {
        if (generationActive) {
            if (timing.startedAtMs == null) {
                timing.startedAtMs = SystemClock.elapsedRealtime()
                timing.elapsedSeconds = 0L
                timing.completedSeconds = null
            }
        } else {
            timing.startedAtMs?.let { startedAt ->
                val duration = ((SystemClock.elapsedRealtime() - startedAt) / 1_000L).coerceAtLeast(1L)
                timing.elapsedSeconds = duration
                timing.completedSeconds = duration
                timing.startedAtMs = null
            }
        }
    }
    LaunchedEffect(timing.startedAtMs) {
        val startedAt = timing.startedAtMs ?: return@LaunchedEffect
        while (true) {
            timing.elapsedSeconds = ((SystemClock.elapsedRealtime() - startedAt) / 1_000L).coerceAtLeast(0L)
            delay(1_000L)
        }
    }
    LaunchedEffect(screenChatId) {
        if (timing.chatId != screenChatId && !generationActive) {
            timing.startedAtMs = null
            timing.elapsedSeconds = 0L
            timing.completedSeconds = null
        }
        timing.chatId = screenChatId
    }
    return timing
}
