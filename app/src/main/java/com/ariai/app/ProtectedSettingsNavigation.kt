package com.ariai.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import com.ariai.app.ui.screens.isSensitiveSettingsRoute

/**
 * While the biometric lock applies, locks protected settings when the app is stopped and asks for
 * authentication again when it returns to the foreground.
 */
@Composable
internal fun ProtectedSettingsLifecycleEffect(
    biometricLockEnabled: Boolean,
    isProtectedSettingsRoute: Boolean,
    onLocked: () -> Unit,
    onUnlockPrompted: () -> Unit
) {
    DisposableEffect(biometricLockEnabled, isProtectedSettingsRoute) {
        val lifecycle = ProcessLifecycleOwner.get().lifecycle
        var backgrounded = false
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                backgrounded = true
                if (biometricLockEnabled && isProtectedSettingsRoute) onLocked()
            } else if (event == Lifecycle.Event.ON_START && backgrounded) {
                backgrounded = false
                if (biometricLockEnabled && isProtectedSettingsRoute) onUnlockPrompted()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
}

/** Leaves a protected settings screen after the user cancels the biometric prompt. */
internal fun leaveProtectedSettings(navController: androidx.navigation.NavHostController) {
    navController.popBackStack()
    if (isProtectedSettingsDestination(navController.currentBackStackEntry?.destination?.route)) {
        navController.popBackStack()
    }
}

private fun isProtectedSettingsDestination(route: String?): Boolean =
    route?.let(::isSensitiveSettingsRoute) == true
