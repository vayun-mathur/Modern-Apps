package com.vayunmathur.web.platform

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.web.MainActivity
import com.vayunmathur.web.R

private const val TAG = "WindowLauncher"

fun launchNewWebWindow(context: Context, incognito: Boolean) {
    val windowId = java.util.UUID.randomUUID().toString()
    val intent = Intent(context, MainActivity::class.java).apply {
        putExtra(MainActivity.EXTRA_WINDOW_ID, windowId)
        putExtra(MainActivity.EXTRA_INCOGNITO, incognito)
        data = "web-window://$windowId".toUri()
        addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                Intent.FLAG_ACTIVITY_NEW_DOCUMENT
        )
    }
    try {
        ExternalIntents.launch(context, intent, context.getString(R.string.open_failed))
    } catch (e: SecurityException) {
        Log.error(TAG, "launchNewWebWindow refused", e)
        AppMessages.show(context.getString(R.string.open_failed))
    }
}
