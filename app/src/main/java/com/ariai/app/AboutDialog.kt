package com.ariai.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ariai.app.ui.theme.*
import com.ariai.app.util.StoreActions
import com.ariai.app.util.tx

/** About dialog: version, developer, support contacts, and the update check. */
@Composable
internal fun AboutDialog(onDismiss: () -> Unit) {
    val aboutShape = paperPopupShape(26.dp)
    val aboutContext = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = paperPopupModifier(aboutShape),
        shape = aboutShape,
        containerColor = AriCard,
        title = { Text(tx("About AriAi"), color = AriInk, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold) },
        text = {
            val uriHandler = LocalUriHandler.current
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${tx("Version")} ${BuildConfig.VERSION_NAME}", color = AriMuted)
                Text(tx("Developer"), fontSize = 12.sp, color = AriMuted)
                Text("وحید مهرابادی", fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = AriInk)
                Text(tx("Software engineer"), color = AriInk)
                Text(tx("Support"), fontSize = 12.sp, color = AriMuted, modifier = Modifier.padding(top = 4.dp))
                Text(
                    "support@ariai.codes",
                    color = AriInk,
                    textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                    modifier = Modifier.clickable { uriHandler.openUri("mailto:support@ariai.codes?subject=AriAi") }
                )
                Text(
                    "www.ariai.codes",
                    color = AriInk,
                    textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                    modifier = Modifier.clickable { uriHandler.openUri("https://www.ariai.codes") }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(tx("Close")) }
        },
        dismissButton = {
            TextButton(onClick = { StoreActions.checkUpdate(aboutContext) }) { Text(tx("Check for updates")) }
        }
    )
}
