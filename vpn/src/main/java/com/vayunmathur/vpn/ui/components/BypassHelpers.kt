package com.vayunmathur.vpn.ui.components

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.provider.Settings
import androidx.activity.result.ActivityResultLauncher
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.vpn.R

private const val TAG = "VpnLaunchers"

/** One selectable row: an installed app the user can route around the tunnel. */
internal data class BypassApp(
    val packageName: String,
    val label: String,
    val icon: Drawable?,
)

/**
 * Android has no public API for reading the "Block connections without VPN" flag, so this
 * states the interaction plainly instead of trying to detect it.
 */
@Composable
internal fun LockdownWarning() {
    val context = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.bypass_lockdown_warning),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Button(
                onClick = { openVpnSettings(context) },
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.open_system_vpn_settings))
            }
        }
    }
}

/** Draws a PackageManager Drawable without pulling in an image-loading dependency. */
@Composable
internal fun AppIconImage(icon: Drawable?) {
    if (icon == null) {
        Box(Modifier.size(40.dp))
        return
    }
    Canvas(Modifier.size(40.dp)) {
        drawIntoCanvas { canvas ->
            icon.setBounds(0, 0, size.width.toInt(), size.height.toInt())
            icon.draw(canvas.nativeCanvas)
        }
    }
}

internal fun loadApps(
    pm: PackageManager,
    selfPackage: String,
): List<BypassApp> {
    val installed =
        runCatching {
            pm.getInstalledApplications(PackageManager.GET_META_DATA)
        }.getOrDefault(emptyList())

    return installed
        .asSequence()
        .filter { it.packageName != selfPackage }
        // Only apps that can actually use the network; the rest would be noise.
        .filter {
            pm.checkPermission(android.Manifest.permission.INTERNET, it.packageName) ==
                PackageManager.PERMISSION_GRANTED
        }.map { info: ApplicationInfo ->
            BypassApp(
                packageName = info.packageName,
                label =
                    runCatching { pm.getApplicationLabel(info).toString() }
                        .getOrDefault(info.packageName),
                icon = runCatching { pm.getApplicationIcon(info) }.getOrNull(),
            )
        }.sortedBy { it.label.lowercase() }
        .toList()
}

internal fun openVpnSettings(context: Context): Boolean {
    val vpnIntent =
        Intent(Settings.ACTION_VPN_SETTINGS).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    val openedDirect =
        try {
            context.startActivity(vpnIntent)
            true
        } catch (expected: ActivityNotFoundException) {
            Log.status(TAG, "ACTION_VPN_SETTINGS unavailable; falling back to Settings", expected)
            false
        } catch (expected: SecurityException) {
            Log.status(TAG, "ACTION_VPN_SETTINGS denied; falling back to Settings", expected)
            false
        }
    if (openedDirect) return true
    return ExternalIntents.launch(
        context = context,
        intent = Intent(Settings.ACTION_SETTINGS),
        failureMessage = context.getString(R.string.cannot_open_vpn_settings),
    )
}

internal fun <I> launchSafely(
    launcher: ActivityResultLauncher<I>,
    input: I,
    failureMessage: String,
): Boolean =
    try {
        launcher.launch(input)
        true
    } catch (expected: ActivityNotFoundException) {
        Log.status(TAG, "No handler for activity result launcher", expected)
        AppMessages.show(failureMessage)
        false
    } catch (expected: SecurityException) {
        Log.status(TAG, "Security denial launching activity result", expected)
        AppMessages.show(failureMessage)
        false
    }
