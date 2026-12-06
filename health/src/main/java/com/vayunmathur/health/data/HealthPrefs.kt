package com.vayunmathur.health.data

import android.content.Context

/**
 * The app's preferences owner for feature toggles. Only this object opens the
 * `health` SharedPreferences file; a corrupt/missing value falls back to the
 * documented default.
 */
object HealthPrefs {
    private const val FILE = "health"
    private const val KEY_WATCH_PASSIVE_SENSING = "watch_passive_sensing_enabled"

    /** Watch passive sensing (Health Services) toggle. Default off: no sensing until the user opts in. */
    fun watchPassiveSensingEnabled(context: Context): Boolean =
        runCatching { prefs(context).getBoolean(KEY_WATCH_PASSIVE_SENSING, false) }.getOrDefault(false)

    fun setWatchPassiveSensingEnabled(context: Context, enabled: Boolean) {
        runCatching { prefs(context).edit().putBoolean(KEY_WATCH_PASSIVE_SENSING, enabled).apply() }
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
