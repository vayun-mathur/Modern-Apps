package com.vayunmathur.games.hub.ui.screens

import android.graphics.drawable.Drawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.games.hub.util.GameIconResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Resolves app icons for [packageNames] off the main thread on [Dispatchers.IO]
 * so `PackageManager.getApplicationIcon` never blocks composition.
 */
@Composable
fun rememberGameIcons(packageNames: Set<String>): Map<String, Drawable?> {
    val context = LocalContext.current.applicationContext
    val icons by produceState<Map<String, Drawable?>>(initialValue = emptyMap(), packageNames) {
        if (packageNames.isEmpty()) {
            value = emptyMap()
            return@produceState
        }
        value =
            withContext(Dispatchers.IO) {
            buildMap(packageNames.size) {
                for (pkg in packageNames) {
                    if (pkg.isNotBlank() && pkg != "unknown") {
                        put(pkg, GameIconResolver.resolveAppIcon(context, pkg))
                    }
                }
            }
        }
    }
    return icons
}
