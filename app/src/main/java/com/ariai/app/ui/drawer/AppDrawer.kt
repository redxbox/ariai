package com.ariai.app.ui.drawer

import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.ui.platform.testTag
import com.ariai.app.util.UiLang
import com.ariai.app.util.tx
import com.ariai.app.util.ChatDateBucket
import com.ariai.app.util.chatDateBucket

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.filled.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import com.ariai.app.ui.theme.*

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ariai.app.data.models.Chat
import com.ariai.app.data.models.Provider
import com.ariai.app.ui.components.ConfirmDeleteChatDialog
import com.ariai.app.ui.components.MenuIconBadge
import com.ariai.app.ui.components.MenuIconTone

private val Ink: Color @Composable @ReadOnlyComposable get() = AriInk
private val DrawerBlueBrush = Brush.horizontalGradient(listOf(AriMenuBlueStart, AriMenuBlueEnd))

private sealed interface DrawerRow {
    data class Header(val id: String, val label: String) : DrawerRow
    data class ChatRow(val chat: Chat) : DrawerRow
}

/** Builds the visible drawer rows: pinned, then folders, then date buckets. Pure and cheap to recompute. */
private fun buildDrawerRows(chats: List<Chat>, query: String, contentMatchIds: Set<String>): List<DrawerRow> {
    // Older databases may contain malformed chat rows. They must never produce a `chat/` route.
    val validChats = chats.filter { it.id.isNotBlank() }
    val filtered = if (query.isBlank()) validChats else validChats.filter { it.title.contains(query, ignoreCase = true) || it.id in contentMatchIds }
    val out = mutableListOf<DrawerRow>()
    val pinned = filtered.filter { it.isPinned }
    if (pinned.isNotEmpty()) {
        out += DrawerRow.Header("header:pinned", tx(ChatDateBucket.PINNED.labelKey))
        pinned.forEach { out += DrawerRow.ChatRow(it) }
    }
    val rest = filtered.filterNot { it.isPinned }.sortedByDescending { it.updatedAt }
    val chatsByFolder = rest.filter { !it.folder.isNullOrBlank() }
        .groupBy { it.folder?.trim().orEmpty().lowercase() }
    val folderLabels = chatsByFolder.mapValues { (_, group) -> group.first().folder?.trim().orEmpty() }
    folderLabels.keys.sorted().forEach { folderKey ->
        val folder = folderLabels.getValue(folderKey)
        val group = chatsByFolder.getValue(folderKey)
        out += DrawerRow.Header("header:folder:$folder", folder)
        group.forEach { out += DrawerRow.ChatRow(it) }
    }
    val unfiledByBucket = rest.filter { it.folder.isNullOrBlank() }
        .groupBy { chatDateBucket(it.updatedAt) }
    ChatDateBucket.values().filter { it != ChatDateBucket.PINNED }.forEach { bucket ->
        val group = unfiledByBucket[bucket].orEmpty()
        if (group.isNotEmpty()) {
            out += DrawerRow.Header("header:${bucket.name.lowercase()}", tx(bucket.labelKey))
            group.forEach { out += DrawerRow.ChatRow(it) }
        }
    }
    return out
}

@Composable
private fun DrawerBrandHeader() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier.size(42.dp).clip(RoundedCornerShape(15.dp))
                .background(Brush.linearGradient(listOf(AriMenuMintStart, AriMenuBlueStart))),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = AriMenuInk, modifier = Modifier.size(21.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text("AriAi", color = Ink, fontWeight = FontWeight.Bold, fontSize = 19.sp)
            Text(tx("Your AI, your way"), color = AriMuted, fontSize = 11.sp)
        }
        Box(Modifier.size(8.dp).clip(CircleShape).background(AriMuted.copy(alpha = 0.55f)))
    }
}

/**
 * Side drawer with searchable, date- and folder-grouped conversations, a local profile/provider card,
 * and compact navigation to the app's main areas.
 */
@Composable
fun ColumnScope.AppDrawerContent(
    chats: List<Chat>,
    currentChatId: String?,
    currentRoute: String,
    activeProvider: Provider?,
    activeModelName: String?,
    onNewChat: () -> Unit,
    onChatClick: (Chat) -> Unit,
    onPinChat: (Chat) -> Unit,
    onDeleteChat: (Chat) -> Unit,
    onSetChatFolder: (Chat, String?) -> Unit,
    onNavigate: (String) -> Unit,
    onAbout: () -> Unit,
    contentMatchIds: Set<String> = emptySet(),
    onSearchTextChange: (String) -> Unit = {}
) {
    var query by remember { mutableStateOf("") }
    androidx.compose.runtime.LaunchedEffect(query) { onSearchTextChange(query) }
    // Use the sampled mint for the main drawer action, keeping text dark for legibility.
    val drawerAccent = AriMenuMintStart
    val folderNames = remember(chats) {
        chats.mapNotNull { it.folder?.trim()?.takeIf(String::isNotEmpty) }
            .distinctBy { it.lowercase() }
            .sortedBy(String::lowercase)
    }

    val rows: List<DrawerRow> = remember(chats, query, contentMatchIds, UiLang.code) {
        buildDrawerRows(chats, query, contentMatchIds)
    }

    Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))

    DrawerBrandHeader()

    Button(
        onClick = onNewChat,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(48.dp),
        shape = RoundedCornerShape(17.dp),
        border = BorderStroke(1.dp, drawerAccent),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp, pressedElevation = 0.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = drawerAccent,
            contentColor = AriMenuInk
        )
    ) {
        Icon(Icons.Default.Add, contentDescription = null, tint = AriMenuInk, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(tx("New chat"), fontWeight = FontWeight.SemiBold)
    }

    // Quick shortcuts: media creation and statistics, one tap away.
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        DrawerShortcut(Icons.Default.Image, tx("Image"), "drawer-shortcut-image", Modifier.weight(1f)) { onNavigate("new_image") }
        DrawerShortcut(Icons.Default.Movie, tx("Videos"), "drawer-shortcut-video", Modifier.weight(1f)) { onNavigate("new_video") }
        DrawerShortcut(Icons.Default.BarChart, tx("Statistics"), "drawer-shortcut-stats", Modifier.weight(1f)) { onNavigate("stats") }
    }

    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        singleLine = true,
        placeholder = { Text(tx("Search conversations"), color = AriMuted, fontSize = 14.sp) },
        leadingIcon = {
            Box(
                Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(DrawerBlueBrush),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Search, contentDescription = null, tint = AriMenuInk, modifier = Modifier.size(17.dp))
            }
        },
        textStyle = LocalTextStyle.current.copy(textAlign = TextAlign.Start, textDirection = TextDirection.ContentOrLtr),
        shape = RoundedCornerShape(17.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = AriPaper,
            unfocusedContainerColor = AriPaper,
            focusedBorderColor = AriLine.copy(alpha = 0.78f),
            unfocusedBorderColor = AriLine.copy(alpha = 0.62f)
        ),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
    )

    // Conversation list
    LazyColumn(
        modifier = Modifier.weight(1f).fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (rows.isEmpty()) {
            item(key = "drawer:empty") {
                Text(
                    if (query.isBlank()) tx("No conversations yet") else tx("No matches"),
                    color = Ink.copy(alpha = 0.45f),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(16.dp)
                )
            }
        }
        itemsIndexed(rows, key = { _, row ->
            when (row) {
                is DrawerRow.Header -> row.id
                is DrawerRow.ChatRow -> "chat:${row.chat.id}"
            }
        }) { _, row ->
            when (row) {
                is DrawerRow.Header -> Text(
                    row.label,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Ink.copy(alpha = 0.45f),
                    modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp)
                )
                is DrawerRow.ChatRow -> ChatRowItem(
                    chat = row.chat,
                    selected = row.chat.id == currentChatId,
                    onClick = { onChatClick(row.chat) },
                    onPin = { onPinChat(row.chat) },
                    onDelete = { onDeleteChat(row.chat) },
                    folderNames = folderNames,
                    onSetFolder = { folder -> onSetChatFolder(row.chat, folder) }
                )
            }
        }
    }

    HorizontalDivider(color = AriInk.copy(alpha = 0.06f), modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))

    // Local profile and active provider: no cloud account is implied.
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = AriPaper,
        border = BorderStroke(1.dp, AriLine.copy(alpha = 0.72f)),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            .clickable { onNavigate("workspace") }
    ) {
        Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(AriFold),
                contentAlignment = Alignment.Center
            ) {
                Text("A", color = Ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(tx("Personal workspace"), color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                Text(
                    activeProvider?.let { provider -> listOfNotNull(provider.name, activeModelName).joinToString(" · ") }
                        ?: tx("No provider selected"),
                    color = Ink.copy(alpha = 0.5f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Box(Modifier.size(7.dp).clip(CircleShape).background(if (activeProvider?.enabled == true) drawerAccent else Ink.copy(alpha = 0.2f)))
        }
    }

    // Footer: quick access to the main areas. Each button opens a real screen.
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        FooterAction(Icons.Default.FolderOpen, tx("Workspace"), currentRoute == "workspace", MenuIconTone.Mint) { onNavigate("workspace") }
        FooterAction(Icons.Default.Person, tx("Agents & prompts"), currentRoute == "agents", MenuIconTone.Mint) { onNavigate("agents") }
        FooterAction(Icons.Default.Search, tx("Search"), currentRoute == "search", MenuIconTone.Blue) { onNavigate("search") }
        FooterAction(Icons.Default.Extension, "MCP", currentRoute == "mcp", MenuIconTone.Blue) { onNavigate("mcp") }
        FooterAction(Icons.Default.Storage, tx("Providers"), currentRoute == "providers", MenuIconTone.Blue) { onNavigate("providers") }
        FooterAction(
            Icons.Default.Settings,
            tx("Settings"),
            currentRoute in setOf("settings", "preferences", "default_model", "search_service", "storage"),
            MenuIconTone.Mint
        ) { onNavigate("settings") }
        FooterAction(Icons.Default.Info, tx("About"), false, MenuIconTone.Blue, onAbout)
    }
    Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
}

@Composable
private fun ChatRowItem(
    modifier: Modifier = Modifier,
    chat: Chat,
    selected: Boolean,
    folderNames: List<String>,
    onClick: () -> Unit,
    onPin: () -> Unit,
    onDelete: () -> Unit,
    onSetFolder: (String?) -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    var showFolderDialog by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var folderName by remember(chat.id, chat.folder) { mutableStateOf(chat.folder.orEmpty()) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) AriMenuBlueStart.copy(alpha = 0.12f) else Color.Transparent)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { if (selected) stateDescription = tx("Current chat") }
            .heightIn(min = 48.dp)
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selected) {
            // A small brand-coloured marker keeps the open chat easy to find without a bright row fill.
            Box(Modifier.size(6.dp).clip(CircleShape).background(AriMenuBlueStart))
            Spacer(Modifier.width(8.dp))
        }
        if (chat.isPinned) {
            Icon(Icons.Default.Star, contentDescription = null, tint = Ink, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            chat.title.ifBlank { tx("New chat") },
            color = Ink,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Box {
            IconButton(onClick = { menu = true }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.MoreVert, contentDescription = tx("Chat options"), tint = Ink.copy(alpha = 0.4f), modifier = Modifier.size(16.dp))
            }
            val menuShape = paperPopupShape(16.dp)
            DropdownMenu(
                expanded = menu,
                onDismissRequest = { menu = false },
                modifier = Modifier.background(AriCard, menuShape).then(paperPopupModifier(menuShape))
            ) {
                DropdownMenuItem(
                    text = { Text(if (chat.isPinned) tx("Unpin") else tx("Pin")) },
                    leadingIcon = { MenuIconBadge(Icons.Default.Star, MenuIconTone.Mint, badgeSize = 30.dp, iconSize = 16.dp) },
                    onClick = { menu = false; onPin() }
                )
                DropdownMenuItem(
                    text = { Text(tx("Move to folder")) },
                    leadingIcon = { MenuIconBadge(Icons.Default.FolderOpen, MenuIconTone.Blue, badgeSize = 30.dp, iconSize = 16.dp) },
                    onClick = { menu = false; folderName = chat.folder.orEmpty(); showFolderDialog = true }
                )
                DropdownMenuItem(
                    text = { Text(tx("Delete")) },
                    leadingIcon = { MenuIconBadge(Icons.Default.Delete, MenuIconTone.Danger, badgeSize = 30.dp, iconSize = 16.dp) },
                    onClick = { menu = false; confirmDelete = true }
                )
            }
        }
    }
    if (showFolderDialog) {
        val dialogShape = paperPopupShape(24.dp)
        AlertDialog(
            onDismissRequest = { showFolderDialog = false },
            modifier = paperPopupModifier(dialogShape),
            shape = dialogShape,
            containerColor = AriCard,
            title = { Text(tx("Move to folder")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = folderName,
                        onValueChange = { folderName = it.take(40) },
                        label = { Text(tx("Folder name")) },
                        placeholder = { Text(tx("e.g. Projects")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    val suggestions = folderNames.filterNot { it.equals(chat.folder, ignoreCase = true) }.take(4)
                    if (suggestions.isNotEmpty()) {
                        Text(tx("Existing folders"), color = Ink.copy(alpha = 0.5f), fontSize = 12.sp)
                        suggestions.chunked(2).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                row.forEach { suggestion ->
                                    AssistChip(onClick = { folderName = suggestion }, label = { Text(suggestion, maxLines = 1) })
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { onSetFolder(folderName.trim().takeIf { it.isNotEmpty() }); showFolderDialog = false }) {
                    Text(tx("Save"))
                }
            },
            dismissButton = {
                Row {
                    if (!chat.folder.isNullOrBlank()) {
                        TextButton(onClick = { onSetFolder(null); showFolderDialog = false }) { Text(tx("Remove folder")) }
                    }
                    TextButton(onClick = { showFolderDialog = false }) { Text(tx("Cancel")) }
                }
            }
        )
    }
    if (confirmDelete) {
        ConfirmDeleteChatDialog(
            onDismiss = { confirmDelete = false },
            onConfirm = { confirmDelete = false; onDelete() }
        )
    }
}

@Composable
private fun FooterAction(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    iconTone: MenuIconTone,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(if (selected) AriMenuBlueStart.copy(alpha = 0.10f) else Color.Transparent)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        MenuIconBadge(icon, iconTone, badgeSize = 34.dp, iconSize = 18.dp)
        Text(
            label,
            fontSize = 14.sp,
            color = Ink,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

@Composable
private fun DrawerShortcut(
    icon: ImageVector,
    label: String,
    tag: String,
    modifier: Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = AriPaper,
        border = BorderStroke(1.dp, AriLine.copy(alpha = 0.72f)),
        modifier = modifier.testTag(tag).clickable(role = Role.Button, onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(icon, contentDescription = null, tint = AriMenuInk, modifier = Modifier.size(18.dp))
            Text(label, fontSize = 11.sp, color = AriInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
