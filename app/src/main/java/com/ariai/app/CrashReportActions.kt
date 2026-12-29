package com.ariai.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.material3.SnackbarHostState
import com.ariai.app.util.tx
import kotlinx.coroutines.launch

/** Copies the crash report to the clipboard and reports the outcome in the snackbar. */
internal fun copyCrashReportToClipboard(
    context: Context,
    report: String,
    snackbarHostState: SnackbarHostState,
    scope: kotlinx.coroutines.CoroutineScope
) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    if (clipboard == null) {
        scope.launch { snackbarHostState.showSnackbar(tx("Could not access the clipboard.")) }
        return
    }
    clipboard.setPrimaryClip(ClipData.newPlainText(tx("Crash report"), report))
    scope.launch { snackbarHostState.showSnackbar(tx("Crash report copied to clipboard.")) }
}
