package com.ariai.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ariai.app.BuildConfig
import com.ariai.app.ui.theme.AriAccent
import com.ariai.app.ui.theme.AriCard
import com.ariai.app.ui.theme.AriInk
import com.ariai.app.ui.theme.AriMuted
import com.ariai.app.util.tx

/** True when this build has a crypto donation address configured. */
internal val donationAddressConfigured: Boolean
    get() = BuildConfig.DONATION_CRYPTO_ADDRESS.isNotBlank()

/** Shows the crypto address with a copy button. Only opened when an address is configured. */
@Composable
internal fun DonationDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val address = BuildConfig.DONATION_CRYPTO_ADDRESS
    val network = BuildConfig.DONATION_CRYPTO_NETWORK
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tx("Support AriAi"), color = AriInk) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    tx("AriAi is free. If it helps you, you can send a crypto donation to the address below."),
                    fontSize = 13.sp,
                    color = AriMuted
                )
                if (network.isNotBlank()) {
                    Text("${tx("Network")}: $network", fontSize = 13.sp, color = AriInk)
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = AriCard,
                    modifier = Modifier.fillMaxWidth().testTag("donation-address")
                ) {
                    Text(
                        address,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = AriInk,
                        modifier = Modifier.padding(12.dp)
                    )
                }
                Text(
                    tx("Donations are optional and do not unlock anything."),
                    fontSize = 12.sp,
                    color = AriMuted
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("donation address", address))
                    onDismiss()
                },
                modifier = Modifier.testTag("donation-copy")
            ) { Text(tx("Copy address"), color = AriAccent) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tx("Close"), color = AriMuted) }
        }
    )
}
