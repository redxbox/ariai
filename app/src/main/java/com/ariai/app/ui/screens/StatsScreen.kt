package com.ariai.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ariai.app.data.local.MessageStatRow
import com.ariai.app.ui.theme.*
import com.ariai.app.util.tx
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** Usage overview: totals, a 12-week activity grid, and the most used models. */
@Composable
fun StatsScreen(
    chatCount: Int,
    stats: List<MessageStatRow>,
    onBack: () -> Unit
) {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val userMessages = stats.count { it.role == "user" }
    val replies = stats.count { it.role == "assistant" }
    val totalTokens = stats.sumOf { it.totalTokens.toLong() }
    val perDay = stats.groupingBy { Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate() }.eachCount()
    val topModels = stats.asSequence()
        .filter { it.role == "assistant" && !it.modelId.isNullOrBlank() }
        .groupingBy { it.modelId!! }.eachCount()
        .entries.sortedByDescending { it.value }.take(5)

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(AriPaper).padding(horizontal = 16.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { StatsTopBar(onBack) }
        item { StatsSummaryCards(chatCount, userMessages, replies, totalTokens) }
        item { ActivityCard(today, perDay) }
        topModelItems(topModels)
    }
}

@Composable
private fun StatsTopBar(onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tx("Back"), tint = AriInk)
        }
        Text(tx("Statistics"), color = AriInk, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun StatsSummaryCards(chatCount: Int, userMessages: Int, replies: Int, totalTokens: Long) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            StatCard(tx("Chats"), chatCount.toString(), Modifier.weight(1f))
            StatCard(tx("Your messages"), userMessages.toString(), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            StatCard(tx("AI replies"), replies.toString(), Modifier.weight(1f))
            StatCard(tx("Tokens used"), "%,d".format(totalTokens), Modifier.weight(1f))
        }
    }
}

@Composable
private fun ActivityCard(today: LocalDate, perDay: Map<LocalDate, Int>) {
    Surface(shape = RoundedCornerShape(18.dp), color = AriCard, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tx("Activity, last 12 weeks"), color = AriInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            ActivityGrid(today = today, perDay = perDay)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(tx("Less"), color = AriMuted, fontSize = 11.sp)
                listOf(0, 1, 3, 6, 11).forEach { level -> Cell(level, size = 12.dp) }
                Text(tx("More"), color = AriMuted, fontSize = 11.sp)
            }
        }
    }
}

private fun LazyListScope.topModelItems(topModels: List<Map.Entry<String, Int>>) {
    item {
        Text(tx("Most used models"), color = AriInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    }
    if (topModels.isEmpty()) {
        item { Text(tx("No replies yet"), color = AriMuted, fontSize = 13.sp) }
    } else {
        items(topModels, key = { it.key }) { entry ->
            Surface(shape = RoundedCornerShape(14.dp), color = AriCard, modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(entry.key, color = AriInk, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1)
                    Text("${entry.value}", color = AriMuted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun StatCard(label: String, value: String, modifier: Modifier) {
    Surface(shape = RoundedCornerShape(16.dp), color = AriCard, modifier = modifier) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(value, color = AriInk, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(label, color = AriMuted, fontSize = 12.sp, maxLines = 1)
        }
    }
}

/** Columns are weeks (oldest on the left), rows are Monday to Sunday. Future days stay empty. */
@Composable
private fun ActivityGrid(today: LocalDate, perDay: Map<LocalDate, Int>) {
    val firstMonday = today.minusWeeks(11).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (week in 0 until 12) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (dow in 0 until 7) {
                    val day = firstMonday.plusDays((week * 7 + dow).toLong())
                    if (day.isAfter(today)) {
                        Spacer(Modifier.size(14.dp))
                    } else {
                        Cell(levelFor(perDay[day] ?: 0), size = 14.dp)
                    }
                }
            }
        }
    }
}

private fun levelFor(count: Int): Int = when {
    count == 0 -> 0
    count <= 2 -> 1
    count <= 5 -> 2
    count <= 10 -> 3
    else -> 4
}

@Composable
private fun Cell(level: Int, size: Dp) {
    val color = when (level) {
        0 -> AriLine.copy(alpha = 0.55f)
        1 -> AriTileBlue.copy(alpha = 0.35f)
        2 -> AriTileBlue.copy(alpha = 0.6f)
        3 -> AriTileBlue.copy(alpha = 0.85f)
        else -> AriTileBlue
    }
    Box(
        modifier = Modifier.size(size).clip(RoundedCornerShape(3.dp)).background(color)
    )
}
