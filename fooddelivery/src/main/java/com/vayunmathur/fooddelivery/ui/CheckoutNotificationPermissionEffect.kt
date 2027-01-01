package com.vayunmathur.fooddelivery.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.vayunmathur.fooddelivery.data.FoodPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val KEY_HAS_ASKED_NOTIFICATIONS = "has_asked_notifications"

/**
 * Contextual notification ask once a checkout session is created and tracking begins:
 * asks at most once and remembers that we asked via [FoodPrefs].
 */
@Composable
fun CheckoutNotificationPermissionEffect(trackingStarted: Boolean) {
    val context = LocalContext.current
    val notificationsLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) {}
    LaunchedEffect(trackingStarted) {
        if (trackingStarted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val shouldAsk =
                withContext(Dispatchers.IO) {
                    val prefs = FoodPrefs.app(context)
                    val alreadyAsked = FoodPrefs.getBoolean(prefs, KEY_HAS_ASKED_NOTIFICATIONS, false)
                    if (!alreadyAsked) {
                        FoodPrefs.putBoolean(prefs, KEY_HAS_ASKED_NOTIFICATIONS, true)
                    }
                    !alreadyAsked
                }
            if (
                shouldAsk &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
