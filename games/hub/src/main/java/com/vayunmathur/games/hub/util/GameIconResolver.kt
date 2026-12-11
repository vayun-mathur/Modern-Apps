package com.vayunmathur.games.hub.util

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.drawable.Drawable
import com.vayunmathur.library.log.Log

/** Singleton holding game icon resolver state and operations. */
object GameIconResolver {

    fun resolveAppIcon(context: Context, packageName: String): Drawable? {
        if (packageName.isBlank() || packageName == "unknown") return null
        return try {
            context.packageManager.getApplicationIcon(packageName)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (e: Resources.NotFoundException) {
            Log.error("GameIconResolver", "Missing icon resource for $packageName", e)
            null
        } catch (e: SecurityException) {
            Log.error("GameIconResolver", "Permission denied loading icon for $packageName", e)
            null
        }
    }
}
