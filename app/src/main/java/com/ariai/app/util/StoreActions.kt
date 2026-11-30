package com.ariai.app.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.ariai.app.BuildConfig

/**
 * Store-specific actions. Store builds (myket, bazaar) use the store's own update intent;
 * the github build opens its release page instead. Store builds never install APKs themselves.
 */
object StoreActions {
    const val RELEASES_URL = "https://github.com/redxbox/ariai/releases"

    val isStoreBuild: Boolean get() = BuildConfig.STORE != "github"

    fun checkUpdate(context: Context) {
        if (isStoreBuild) {
            open(context, BuildConfig.UPDATE_URI, BuildConfig.STORE_PACKAGE)
        } else {
            open(context, RELEASES_URL, null)
        }
    }

    private fun open(context: Context, uri: String, packageName: String?) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).apply {
            packageName?.let { setPackage(it) }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
            .onFailure { Toast.makeText(context, tx("Install the store app to use this."), Toast.LENGTH_LONG).show() }
    }
}
