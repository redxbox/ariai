package com.ariai.app.ui.screens
import androidx.compose.material.icons.filled.History
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.ariai.app.data.models.AIModel
import com.ariai.app.data.models.Provider
import com.ariai.app.data.models.ProviderType
import com.ariai.app.data.models.favoriteKey
import com.ariai.app.data.remote.ConnectionResult
import com.ariai.app.ui.components.ProviderBrandMark
import com.ariai.app.ui.theme.*
import com.ariai.app.util.tx
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// Provider list, model details, and row composables for the model picker workspace.

@Composable
internal fun ProviderBadge(provider: Provider?, isAllModels: Boolean, selected: Boolean, size: Dp) {
    val shape = RoundedCornerShape(size * 0.32f)
    Surface(
        modifier = Modifier.size(size),
        shape = shape,
        color = if (selected) AriCard.copy(alpha = 0.8f) else AriTint.copy(alpha = 0.75f),
        tonalElevation = 0.dp
    ) {
        Box(contentAlignment = Alignment.Center) {
            when {
                isAllModels -> AllModelsGlyph(size = size * 0.54f)
                provider != null && provider.type in setOf(ProviderType.OPENAI_COMPATIBLE, ProviderType.CUSTOM) ->
                    ServerStackGlyph(modifier = Modifier.size(size * 0.62f), tint = AriInk)
                provider != null -> ProviderBrandMark(provider = provider, size = size * 0.80f)
            }
        }
    }
}

@Composable
internal fun AllModelsGlyph(size: Dp) {
    Column(
        modifier = Modifier.size(size),
        verticalArrangement = Arrangement.spacedBy(size * 0.14f)
    ) {
        repeat(2) {
            Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(size * 0.14f)) {
                repeat(2) {
                    Box(
                        Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(size * 0.18f)).background(AriAccent)
                    )
                }
            }
        }
    }
}

@Composable
internal fun ServerStackGlyph(modifier: Modifier = Modifier, tint: Color) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = size.minDimension * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val left = size.width * 0.10f
        val right = size.width * 0.90f
        val boxHeight = size.height * 0.32f
        val firstTop = size.height * 0.12f
        val secondTop = size.height * 0.56f
        drawRoundRect(
            color = tint,
            topLeft = androidx.compose.ui.geometry.Offset(left, firstTop),
            size = androidx.compose.ui.geometry.Size(right - left, boxHeight),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.minDimension * 0.12f),
            style = stroke
        )
        drawRoundRect(
            color = tint,
            topLeft = androidx.compose.ui.geometry.Offset(left, secondTop),
            size = androidx.compose.ui.geometry.Size(right - left, boxHeight),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.minDimension * 0.12f),
            style = stroke
        )
        listOf(firstTop + boxHeight * 0.5f, secondTop + boxHeight * 0.5f).forEach { y ->
            drawCircle(tint, radius = size.minDimension * 0.045f, center = androidx.compose.ui.geometry.Offset(size.width * 0.28f, y))
        }
    }
}

/** Label, count, mark and optional test tag for one picker group header. */
internal data class PickerGroupHeaderSpec(
    val title: String,
    val count: Int,
    val mark: PickerGroupMark,
    val testTag: String = ""
)

@Composable
internal fun PickerGroupHeader(
    spec: PickerGroupHeaderSpec,
    expanded: Boolean,
    onClick: () -> Unit
) {
    val title = spec.title
    val count = spec.count
    val mark = spec.mark
    val headerTag = spec.testTag.ifBlank { "model-group-${title.lowercase().replace(' ', '-')}" }
    val headerColor by animateColorAsState(
        targetValue = if (expanded) AriTint.copy(alpha = 0.68f) else AriTint.copy(alpha = 0.30f),
        animationSpec = tween(durationMillis = 190, easing = FastOutSlowInEasing),
        label = "model-group-surface"
    )
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "model-group-chevron"
    )
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = headerColor,
        tonalElevation = 0.dp,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(headerTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when (mark) {
                PickerGroupMark.FAVORITES -> Surface(
                    modifier = Modifier.size(26.dp),
                    shape = CircleShape,
                    color = AriTint
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Favorite, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
                    }
                }
                PickerGroupMark.RECENT -> Surface(
                    modifier = Modifier.size(26.dp),
                    shape = CircleShape,
                    color = AriTileBlue
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.History, contentDescription = null, tint = AriMenuInk, modifier = Modifier.size(14.dp))
                    }
                }
                is PickerGroupMark.BRAND -> ProviderBrandMark(
                    type = providerTypeForFamily(mark.name),
                    name = mark.name,
                    size = 26.dp
                )
            }
            Column(modifier = Modifier.widthIn(max = 220.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    title,
                    modifier = Modifier.testTag("$headerTag-title"),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AriInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(modelCountLabel(count), fontSize = 9.sp, color = AriMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(
                Icons.Default.KeyboardArrowRight,
                contentDescription = if (expanded) tx("Show less") else tx("Show all models"),
                tint = AriMuted,
                modifier = Modifier.size(18.dp).rotate(arrowRotation).testTag("$headerTag-expand-arrow")
            )
        }
    }
}

internal sealed interface PickerGroupMark {
    data object FAVORITES : PickerGroupMark
    data object RECENT : PickerGroupMark
    data class BRAND(val name: String) : PickerGroupMark
}

/** Selection and favorite flags for one picker row. */
internal data class PickerRowStatus(val selected: Boolean, val favorite: Boolean)

@Composable
internal fun PickerModelRow(
    entry: PickerModelEntry,
    status: PickerRowStatus,
    onSelect: () -> Unit,
    onToggleFavorite: () -> Unit
) {
    val selected = status.selected
    val favorite = status.favorite
    val selectedColor by animateColorAsState(
        targetValue = if (selected) AriTint.copy(alpha = 0.68f) else Color.Transparent,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "picker-model-selection"
    )
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = selectedColor,
        border = if (selected) BorderStroke(0.55.dp, AriLine.copy(alpha = 0.48f)) else null,
        tonalElevation = 0.dp,
        modifier = Modifier.fillMaxWidth()
            .animateContentSize(tween(durationMillis = 160, easing = FastOutSlowInEasing))
            .clickable(onClick = onSelect)
            .testTag("model-row-${entry.provider.id}-${entry.model.id}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(start = 9.dp, end = 3.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ModelCubeGlyph(modifier = Modifier.size(22.dp), tint = AriInk)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        entry.model.displayName.ifBlank { entry.model.id },
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = AriInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (selected) {
                        Surface(shape = RoundedCornerShape(50), color = AriTint) {
                            Text(tx("Selected"), fontSize = 9.sp, color = AriMuted, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                        }
                    }
                }
                Text(
                    modelSummary(entry),
                    fontSize = 10.sp,
                    color = AriMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onToggleFavorite, modifier = Modifier.size(38.dp)) {
                Icon(
                    if (favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = if (favorite) tx("Remove from favorites") else tx("Add to favorites"),
                    tint = if (favorite) MaterialTheme.colorScheme.primary else AriMuted.copy(alpha = 0.72f),
                    modifier = Modifier.size(17.dp)
                )
            }
            RadioButton(
                selected = selected,
                onClick = onSelect,
                modifier = Modifier.size(40.dp),
                colors = RadioButtonDefaults.colors(
                    selectedColor = MaterialTheme.colorScheme.primary,
                    unselectedColor = AriMuted.copy(alpha = 0.48f)
                )
            )
        }
    }
}

@Composable
internal fun ModelCubeGlyph(modifier: Modifier = Modifier, tint: Color) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val centerX = w * 0.5f
        val centerY = h * 0.5f
        val strokeWidth = size.minDimension * 0.075f
        val outline = Path().apply {
            moveTo(centerX, h * 0.08f)
            lineTo(w * 0.91f, h * 0.29f)
            lineTo(w * 0.91f, h * 0.71f)
            lineTo(centerX, h * 0.93f)
            lineTo(w * 0.09f, h * 0.71f)
            lineTo(w * 0.09f, h * 0.29f)
            close()
        }
        drawPath(outline, tint, style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawLine(tint, androidx.compose.ui.geometry.Offset(centerX, h * 0.08f), androidx.compose.ui.geometry.Offset(centerX, centerY), strokeWidth, cap = StrokeCap.Round)
        drawLine(tint, androidx.compose.ui.geometry.Offset(w * 0.09f, h * 0.29f), androidx.compose.ui.geometry.Offset(centerX, centerY), strokeWidth, cap = StrokeCap.Round)
        drawLine(tint, androidx.compose.ui.geometry.Offset(w * 0.91f, h * 0.29f), androidx.compose.ui.geometry.Offset(centerX, centerY), strokeWidth, cap = StrokeCap.Round)
        drawLine(tint, androidx.compose.ui.geometry.Offset(centerX, centerY), androidx.compose.ui.geometry.Offset(centerX, h * 0.93f), strokeWidth, cap = StrokeCap.Round)
    }
}

@Composable
internal fun ExpandPickerModelsButton(
    expanded: Boolean,
    count: Int,
    tag: String,
    onClick: () -> Unit
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp).testTag(tag),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = AriAccent)
    ) {
        Icon(
            if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
            contentDescription = null,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            if (expanded) tx("Show fewer models") else "${tx("Show all models")} ($count)",
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
internal fun EmptyModelResults(query: String, hasProviders: Boolean) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 30.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Text(
            if (query.isBlank()) tx("No models available") else tx("No matching models"),
            fontWeight = FontWeight.SemiBold,
            color = AriInk
        )
        if (query.isBlank() && !hasProviders) {
            Text(tx("Add a provider with at least one model."), color = AriMuted, fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

@Composable
internal fun ConnectionStatus(result: ConnectionResult, modifier: Modifier = Modifier) {
    when (result) {
        is ConnectionResult.Ok -> Text(
            "${tx("Connected")} · ${result.durationMs} ms · ${result.models} ${tx("models")}",
            modifier = modifier,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = AriAccent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        is ConnectionResult.Failed -> Text(
            result.problem + (result.code?.let { " (HTTP $it)" } ?: ""),
            modifier = modifier,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = AriError,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

internal fun modelFamilyKey(model: AIModel): String {
    val idAndName = "${model.id} ${model.displayName}".lowercase()
    return when {
        "gpt" in idAndName || "openai" in idAndName -> "chatgpt"
        "gemini" in idAndName -> "gemini"
        "claude" in idAndName || "anthropic" in idAndName -> "claude"
        "deepseek" in idAndName -> "deepseek"
        "qwen" in idAndName -> "qwen"
        "llama" in idAndName || "meta-llama" in idAndName -> "meta"
        "mistral" in idAndName || "mixtral" in idAndName -> "mistral"
        "cohere" in idAndName || "command-r" in idAndName -> "cohere"
        "phi-" in idAndName || "phi " in idAndName -> "microsoft"
        else -> OTHER_MODELS_KEY
    }
}

internal fun modelFamilyTitle(model: AIModel): String = when (modelFamilyKey(model)) {
    "chatgpt" -> "ChatGPT"
    "gemini" -> "Gemini"
    "claude" -> "Claude"
    "deepseek" -> "DeepSeek"
    "qwen" -> "Qwen"
    "meta" -> "Meta"
    "mistral" -> "Mistral"
    "cohere" -> "Cohere"
    "microsoft" -> "Microsoft"
    else -> tx("Other models")
}

internal fun modelFamilyOrder(key: String): Int = when (key) {
    "chatgpt" -> 0
    "gemini" -> 1
    "claude" -> 2
    "deepseek" -> 3
    "qwen" -> 4
    "meta" -> 5
    "mistral" -> 6
    "cohere" -> 7
    "microsoft" -> 8
    else -> 9
}

internal fun providerTypeForFamily(name: String): ProviderType = when (name) {
    "ChatGPT" -> ProviderType.OPENAI
    "Gemini" -> ProviderType.GEMINI
    "Claude" -> ProviderType.ANTHROPIC
    else -> ProviderType.CUSTOM
}

internal fun modelSummary(entry: PickerModelEntry): String {
    val model = entry.model
    val distinctId = model.id.takeIf { it.isNotBlank() && !it.equals(model.displayName, ignoreCase = true) }
    val details = buildList {
        if (distinctId != null) add(distinctId)
        if (model.supportsVision) add(tx("Vision"))
        if (model.supportsFunctionCalling) add(tx("Tools"))
        if (model.supportsImageGen) add(tx("Image"))
        if (model.supportsAudioGen) add(tx("Audio"))
        if (model.supportsVideoGen) add(tx("Video"))
    }
    return details.joinToString(" · ").ifBlank { entry.provider.name }
}

internal fun modelCountLabel(count: Int): String = "$count ${tx("models")}"
