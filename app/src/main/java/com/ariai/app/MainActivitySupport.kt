package com.ariai.app

import androidx.compose.runtime.remember
import com.ariai.app.ui.screens.StatsScreen
import com.ariai.app.ui.theme.*
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.ariai.app.ui.components.CrashReportNotice
import com.ariai.app.ui.drawer.AppDrawerContent
import com.ariai.app.ui.screens.*
import com.ariai.app.ui.theme.AriAiTheme
import com.ariai.app.data.models.McpServerItem
import com.ariai.app.data.models.OAuth2Config
import com.ariai.app.data.models.Provider
import com.ariai.app.data.models.ProviderType
import com.ariai.app.data.remote.OAuthAuthorizationLauncher
import com.ariai.app.data.models.SearchMode
import com.ariai.app.util.UiLang
import com.ariai.app.util.StoreActions
import com.ariai.app.util.tx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Helpers for the main activity: biometric access for protected settings and model usage counts. */
/** True when the device can authenticate with the sensitive-settings authenticator types. */
internal fun canAuthenticateSensitiveSettings(activity: FragmentActivity): Boolean =
    androidx.biometric.BiometricManager.from(activity).canAuthenticate(biometricAuthenticatorTypes()) ==
        androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS

/** Outcome of one biometric prompt for the protected settings screens. */
internal class ProtectedAccess(val authenticated: Boolean, val error: String?)

/** Runs the biometric prompt when the device supports it, and reports either access or the reason it failed. */
internal suspend fun promptProtectedSettingsAccess(activity: FragmentActivity?): ProtectedAccess = when {
    activity == null || !canAuthenticateSensitiveSettings(activity) ->
        ProtectedAccess(false, tx("Biometric authentication is unavailable."))
    authenticateSensitiveSettings(activity) -> ProtectedAccess(true, null)
    else -> ProtectedAccess(false, tx("Authentication was cancelled or failed."))
}

/** Up to six recently used assistant models, most recent first, for the picker's recent group. */
internal fun recentModelKeysOf(messageStats: List<com.ariai.app.data.local.MessageStatRow>): List<String> =
    messageStats.asSequence()
        .filter { it.role == "assistant" && !it.modelId.isNullOrBlank() }
        .sortedByDescending { it.timestamp }
        .map { com.ariai.app.data.models.favoriteKey(it.providerId.orEmpty(), it.modelId!!) }
        .distinct()
        .take(6)
        .toList()

/** How many chats use each (provider, model) pair, counting per-chat overrides before the chat's own settings. */
internal fun modelUsageCountsOf(
    chats: List<com.ariai.app.data.models.Chat>,
    modelOverrides: Map<String, Pair<String, String>>
): Map<Pair<String, String>, Int> =
    chats.mapNotNull { savedChat ->
        val override = modelOverrides[savedChat.id]
        val providerId = override?.first ?: savedChat.providerId
        val modelId = override?.second ?: savedChat.modelId
        if (providerId != null && modelId != null) providerId to modelId else null
    }.groupingBy { it }.eachCount()
