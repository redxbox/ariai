package com.ariai.app.util

import android.app.Application
import com.ariai.app.BuildConfig
import io.sentry.SentryOptions
import io.sentry.android.core.SentryAndroid

/**
 * Optional crash reporting. Off by default: nothing is sent until the user turns it on
 * in Preferences. The consent flag is checked on every event and breadcrumb, so turning
 * it off takes effect immediately without restarting the app.
 */
object CrashReporting {
    @Volatile
    var userEnabled: Boolean = false

    fun init(application: Application) {
        val dsn = BuildConfig.SENTRY_DSN
        if (dsn.isBlank()) return
        SentryAndroid.init(application) { options ->
            options.dsn = dsn
            options.isSendDefaultPii = false
            options.isEnableAutoSessionTracking = false
            options.tracesSampleRate = 0.0
            options.isAttachScreenshot = false
            options.isAttachViewHierarchy = false
            options.isEnableUserInteractionBreadcrumbs = false
            options.beforeSend = SentryOptions.BeforeSendCallback { event, _ ->
                if (userEnabled) event else null
            }
            options.beforeBreadcrumb = SentryOptions.BeforeBreadcrumbCallback { breadcrumb, _ ->
                if (userEnabled) breadcrumb else null
            }
        }
    }
}
