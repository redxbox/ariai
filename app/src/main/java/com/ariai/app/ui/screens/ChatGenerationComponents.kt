package com.ariai.app.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ariai.app.data.remote.ToolExecutionPhase
import com.ariai.app.data.remote.ToolExecutionUpdate
import com.ariai.app.ui.theme.*
import com.ariai.app.util.UiLang
import com.ariai.app.util.tx
import java.text.NumberFormat
import java.util.Locale

private val Accent: Color @Composable @ReadOnlyComposable get() = AriAccent
private val Ink: Color @Composable @ReadOnlyComposable get() = AriInk
private val Muted: Color @Composable @ReadOnlyComposable get() = AriMuted

@Composable
internal fun ToolExecutionTimeline(updates: List<ToolExecutionUpdate>) {
    val finished = updates.filterNot { it.phase.isActive }
    if (finished.isEmpty()) return
    val visible = finished.takeLast(3)
    Column(
        modifier = Modifier.padding(start = 8.dp).testTag("chat-tool-timeline"),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        if (finished.size > visible.size) {
            Text(
                text = "+${finished.size - visible.size}",
                color = Muted.copy(alpha = 0.72f),
                fontSize = 10.sp
            )
        }
        visible.forEach { update ->
            val label = tx(update.label)
            val statusText = when (update.phase) {
                ToolExecutionPhase.COMPLETED -> if (update.elapsedMs >= 1_000L) {
                    "$label · ${formatGenerationDuration(update.elapsedMs / 1_000L)}"
                } else label
                ToolExecutionPhase.FAILED -> "$label · ${tx("Failed")}"
                ToolExecutionPhase.CANCELLED -> "$label · ${tx("Stopped")}"
                ToolExecutionPhase.CALLING -> "$label · ${tx("Calling tool")}"
                ToolExecutionPhase.RUNNING -> "$label · ${tx("Executing")}"
            }
            val icon = when (update.phase) {
                ToolExecutionPhase.COMPLETED -> Icons.Default.Check
                ToolExecutionPhase.FAILED -> Icons.Default.ErrorOutline
                ToolExecutionPhase.CANCELLED -> Icons.Default.Stop
                ToolExecutionPhase.CALLING, ToolExecutionPhase.RUNNING -> Icons.Default.MoreHoriz
            }
            Row(
                modifier = Modifier.testTag("chat-tool-execution-step"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(icon, contentDescription = null, tint = Muted.copy(alpha = 0.75f), modifier = Modifier.size(13.dp))
                Text(
                    statusText,
                    color = Muted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
internal fun GenerationStatus(label: String, elapsedSeconds: Long, active: Boolean) {
    val duration = formatGenerationDuration(elapsedSeconds)
    val statusText = if (elapsedSeconds > 0L) "$label · $duration" else label
    Surface(
        shape = RoundedCornerShape(50),
        color = AriTint,
        modifier = Modifier.padding(start = 4.dp).widthIn(max = 360.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (active) {
                CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 1.8.dp, color = Accent)
            } else {
                Icon(Icons.Default.Check, contentDescription = null, tint = Muted, modifier = Modifier.size(14.dp))
            }
            Text(
                statusText,
                modifier = Modifier.testTag(if (active) "chat-generation-status-active" else "chat-generation-status-complete"),
                color = Muted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Live status card while a reply is being generated. Layout follows the agent
 * card style: a small ink glyph and a shimmering status line with an elapsed
 * clock on the right, then one indented step list with a thin rail. Active
 * tool calls appear as a tinted chip, so the step being run stands out.
 */
internal enum class GenerationStageState { DONE, ACTIVE, PENDING }

/** A real stage of the current reply, shown by default while waiting. */
internal data class GenerationStage(val label: String, val state: GenerationStageState)

/** Label, elapsed time and thinking stages shown in the generation work card header. */
internal data class GenerationWorkStatus(
    val label: String,
    val elapsedSeconds: Long,
    val stages: List<GenerationStage> = emptyList()
)

@Composable
internal fun GenerationWorkCard(
    status: GenerationWorkStatus,
    updates: List<ToolExecutionUpdate>,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = AriCard,
        border = BorderStroke(0.75.dp, AriLine.copy(alpha = 0.9f)),
        modifier = modifier
            .padding(start = 4.dp)
            .widthIn(max = 380.dp)
            .animateContentSize(tween(200, easing = FastOutSlowInEasing))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            GenerationWorkHeader(status.label, status.elapsedSeconds)
            if (status.stages.isNotEmpty()) {
                GenerationThinkingLines(status.stages)
            }
            GenerationTimeline(updates)
        }
    }
}

@Composable
private fun GenerationWorkHeader(label: String, elapsedSeconds: Long) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        AgentGlyph()
        ShimmerStatusText(
            text = label,
            modifier = Modifier
                .weight(1f)
                .testTag("chat-generation-status-active")
        )
        if (elapsedSeconds > 0L) {
            Text(
                text = formatGenerationClock(elapsedSeconds),
                color = Muted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                modifier = Modifier.testTag("chat-generation-elapsed")
            )
        }
    }
}

/** Last eight tool updates with a "+N" marker for older hidden ones. */
@Composable
private fun GenerationTimeline(updates: List<ToolExecutionUpdate>) {
    val steps = updates.takeLast(8)
    val hiddenCount = updates.size - steps.size
    if (steps.isEmpty()) return
    Row(
        modifier = Modifier
            .testTag("chat-tool-timeline")
            .height(IntrinsicSize.Min)
    ) {
        Box(
            modifier = Modifier
                .padding(start = 10.dp, end = 1.dp)
                .width(1.dp)
                .fillMaxHeight()
                .background(AriLine)
        )
        Column(
            modifier = Modifier
                .padding(start = 8.dp)
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (hiddenCount > 0) {
                Text("+$hiddenCount", color = Muted.copy(alpha = 0.7f), fontSize = 10.sp)
            }
            steps.forEach { update -> GenerationWorkStep(update) }
        }
    }
}

/** Step label with its phase, plus the duration for steps that took at least a second. */
private fun generationStepStatusText(update: ToolExecutionUpdate, label: String): String = when (update.phase) {
    ToolExecutionPhase.COMPLETED -> if (update.elapsedMs >= 1_000L) {
        "$label · ${formatGenerationDuration(update.elapsedMs / 1_000L)}"
    } else {
        label
    }
    ToolExecutionPhase.FAILED -> "$label · ${tx("Failed")}"
    ToolExecutionPhase.CANCELLED -> "$label · ${tx("Stopped")}"
    ToolExecutionPhase.CALLING -> "$label · ${tx("Calling tool")}"
    ToolExecutionPhase.RUNNING -> "$label · ${tx("Executing")}"
}

@Composable
private fun GenerationWorkStep(update: ToolExecutionUpdate) {
    val label = tx(update.label)
    val statusText = generationStepStatusText(update, label)
    val active = update.phase.isActive
    Row(
        modifier = Modifier.testTag("chat-tool-execution-step"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        when (update.phase) {
            ToolExecutionPhase.CALLING, ToolExecutionPhase.RUNNING -> PulsingWorkDot()
            ToolExecutionPhase.COMPLETED -> Icon(
                Icons.Default.Check,
                contentDescription = null,
                tint = Muted,
                modifier = Modifier.size(12.dp)
            )
            ToolExecutionPhase.FAILED -> Icon(
                Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = Muted,
                modifier = Modifier.size(12.dp)
            )
            ToolExecutionPhase.CANCELLED -> Icon(
                Icons.Default.Stop,
                contentDescription = null,
                tint = Muted,
                modifier = Modifier.size(12.dp)
            )
        }
        Text(
            statusText,
            color = if (active) Ink else Muted,
            fontSize = 12.sp,
            fontFamily = if (active) FontFamily.Monospace else null,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(8.dp))
                .background(if (active) AriTint else Color.Transparent)
                .padding(horizontal = if (active) 8.dp else 0.dp, vertical = if (active) 4.dp else 0.dp)
        )
    }
}

/** Small ink square with a breathing dot: the agent mark used in the work card. */
@Composable
private fun AgentGlyph() {
    val ink = AriInk
    val paper = AriCard
    val alpha = rememberPulseAlpha(0.45f, 1f)
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(ink),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(paper.copy(alpha = alpha))
        )
    }
}

/** Status line whose highlight sweeps across the text, like a live "working" label. */
@Composable
private fun ShimmerStatusText(text: String, modifier: Modifier = Modifier) {
    val ink = AriInk
    val muted = AriMuted
    val transition = rememberInfiniteTransition(label = "generation-shimmer")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart),
        label = "generation-shimmer-progress"
    )
    Text(
        text = text,
        modifier = modifier,
        style = TextStyle(
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            brush = Brush.linearGradient(
                colors = listOf(muted, ink, muted),
                start = Offset(progress * 900f - 300f, 0f),
                end = Offset(progress * 900f, 0f)
            )
        ),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

/** Small breathing dot for an active step. */
@Composable
private fun PulsingWorkDot() {
    val ink = AriInk
    val alpha = rememberPulseAlpha(0.35f, 1f)
    Box(
        modifier = Modifier
            .size(8.dp)
            .clip(CircleShape)
            .background(ink.copy(alpha = alpha))
    )
}

@Composable
private fun rememberPulseAlpha(from: Float, to: Float): Float {
    val transition = rememberInfiniteTransition(label = "generation-work-dot")
    val alpha by transition.animateFloat(
        initialValue = from,
        targetValue = to,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "generation-work-dot-alpha"
    )
    return alpha
}

/** Monospace-style mm:ss clock, digits follow the UI language. */
private fun formatGenerationClock(totalSeconds: Long): String {
    val numbers = NumberFormat.getIntegerInstance(Locale.forLanguageTag(UiLang.code))
    val minutes = (totalSeconds / 60L).coerceAtMost(99L)
    val seconds = totalSeconds % 60L
    return "${numbers.format(minutes).padStart(2, '0')}:${numbers.format(seconds).padStart(2, '0')}"
}

private fun formatGenerationDuration(totalSeconds: Long): String {
    val numbers = NumberFormat.getIntegerInstance(Locale.forLanguageTag(UiLang.code))
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return if (minutes == 0L) {
        "${numbers.format(totalSeconds)} ${tx("sec")}"
    } else if (seconds == 0L) {
        "${numbers.format(minutes)} ${tx("min")}"
    } else {
        "${numbers.format(minutes)} ${tx("min")} ${numbers.format(seconds)} ${tx("sec")}"
    }
}

/**
 * Thinking lines, ChatGPT-style: only the last few steps show. The newest step is
 * bold and full strength, the active one shimmers, and older steps fade out.
 */
@Composable
private fun GenerationThinkingLines(stages: List<GenerationStage>) {
    val visible = stages.filter { it.state != GenerationStageState.PENDING }.takeLast(3)
    Column(
        modifier = Modifier.testTag("chat-generation-stages"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        visible.forEachIndexed { index, stage ->
            val age = visible.size - 1 - index
            val text = tx(stage.label)
            val isNewest = age == 0
            val alpha = when (age) {
                0 -> 1f
                1 -> 0.55f
                else -> 0.3f
            }
            if (stage.state == GenerationStageState.ACTIVE) {
                ShimmerStatusText(
                    text = text,
                    modifier = Modifier.testTag("chat-generation-stage")
                )
            } else {
                Text(
                    text,
                    modifier = Modifier.testTag("chat-generation-stage"),
                    color = Ink.copy(alpha = alpha),
                    fontSize = 13.sp,
                    fontWeight = if (isNewest) FontWeight.SemiBold else FontWeight.Normal
                )
            }
        }
    }
}
