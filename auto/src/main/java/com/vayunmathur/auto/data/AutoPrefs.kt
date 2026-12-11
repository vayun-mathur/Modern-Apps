package com.vayunmathur.auto.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

/**
 * Single preferences owner for `:auto`.
 *
 * Owns both the shared DataStore entry (pinned car-dock apps, backed up via
 * `data_extraction_rules.xml`) and the device-local SharedPreferences files
 * (messaging consent, music-capture consent, and refused car-app versions,
 * deliberately excluded from backup). Every read recovers from corruption
 * (mismatched value types, I/O errors, or malformed entries) with documented
 * fail-closed defaults instead of crashing.
 */
object AutoPrefs {
    /** Max pinned apps in the car dock. Enforced on read and write. */
    const val MAX_PINNED = 5

    /** Sentinel for a car app that has not refused this host. */
    const val NOT_REFUSED = -1L

    /** Ordered pinned car-app ids; recovers to empty on DataStore I/O errors. */
    fun pinnedFlow(context: Context): Flow<List<String>> =
        DataStoreUtils
            .getInstance(context)
            .stringFlow(KEY_PINNED)
            .catch { err ->
                if (err is CancellationException) throw err
                Log.status(TAG, "pinned apps flow read failed; using empty dock", err)
                emit("")
            }.map { it.toSanitizedIdList() }

    /** Synchronous pinned-order snapshot; recovers to empty on failure. */
    fun pinnedNow(context: Context): List<String> =
        runCatching {
            DataStoreUtils
                .getInstance(context)
                .getString(KEY_PINNED)
                ?.toSanitizedIdList()
                .orEmpty()
        }.getOrElse { err ->
            Log.status(TAG, "pinned apps snapshot read failed; using empty dock", err)
            emptyList()
        }

    /** Replaces the pinned order wholesale, sanitizing, deduplicating, and capping at [MAX_PINNED]. */
    suspend fun setPinned(
        context: Context,
        ids: List<String>,
    ): List<String> {
        val clean = sanitizeIds(ids)
        try {
            DataStoreUtils
                .getInstance(context)
                .setString(KEY_PINNED, clean.joinToString(SEPARATOR))
        } catch (ce: CancellationException) {
            throw ce
        } catch (io: IOException) {
            Log.status(TAG, "failed to persist pinned apps", io)
        }
        return clean
    }

    /** Atomically updates the pinned order inside a single DataStore edit. */
    suspend fun updatePinned(
        context: Context,
        transform: (List<String>) -> List<String>?,
    ): List<String>? {
        var updated: List<String>? = null
        try {
            DataStoreUtils.getInstance(context).updateString(KEY_PINNED) { raw ->
                val current = raw.orEmpty().toSanitizedIdList()
                val next = transform(current)
                if (next == null) {
                    current.joinToString(SEPARATOR)
                } else {
                    val clean = sanitizeIds(next)
                    updated = clean
                    clean.joinToString(SEPARATOR)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (io: IOException) {
            Log.status(TAG, "failed to update pinned apps", io)
            return null
        }
        return updated
    }

    /** Whether message mirroring is consented on this device (fail-closed: false). */
    fun isMessagingConsented(context: Context): Boolean =
        readBooleanSafe(
            context = context,
            file = FILE_MESSAGING,
            key = KEY_MESSAGING_CONSENT,
            default = false,
        )

    /** Persists the messaging-mirror consent switch. */
    fun setMessagingConsented(
        context: Context,
        consented: Boolean,
    ) {
        writeSafe(context, FILE_MESSAGING) { putBoolean(KEY_MESSAGING_CONSENT, consented) }
    }

    /** Whether music capture is consented on this device (fail-closed: false). */
    fun isMusicCaptureConsented(context: Context): Boolean =
        readBooleanSafe(
            context = context,
            file = FILE_MUSIC_CAPTURE,
            key = KEY_MUSIC_CONSENT,
            default = false,
        )

    /** Persists the music-capture consent switch. */
    fun setMusicCaptureConsented(
        context: Context,
        consented: Boolean,
    ) {
        writeSafe(context, FILE_MUSIC_CAPTURE) { putBoolean(KEY_MUSIC_CONSENT, consented) }
    }

    /** Version code at which [componentKey] refused this host, or [NOT_REFUSED]. */
    fun refusedVersion(
        context: Context,
        componentKey: String,
    ): Long =
        readLongSafe(
            context = context,
            file = FILE_REFUSED_APPS,
            key = componentKey,
            default = NOT_REFUSED,
        )

    /** Records [versionCode] for [componentKey], bounding total stored entries. */
    fun markRefusedVersion(
        context: Context,
        componentKey: String,
        versionCode: Long,
    ) {
        val prefs = openSharedPrefs(context, FILE_REFUSED_APPS) ?: return
        val existingKeys = runCatching { prefs.all.keys.toList() }.getOrDefault(emptyList())
        writeSafe(context, FILE_REFUSED_APPS) {
            if (componentKey !in existingKeys && existingKeys.size >= MAX_REFUSED_ENTRIES) {
                existingKeys.take(existingKeys.size - MAX_REFUSED_ENTRIES + 1).forEach { remove(it) }
            }
            putLong(componentKey, versionCode)
        }
    }

    private fun readBooleanSafe(
        context: Context,
        file: String,
        key: String,
        default: Boolean,
    ): Boolean {
        val prefs = openSharedPrefs(context, file) ?: return default
        return try {
            prefs.getBoolean(key, default)
        } catch (cce: ClassCastException) {
            Log.status(TAG, "corrupted boolean pref $file/$key; resetting to $default", cce)
            runCatching { prefs.edit { remove(key) } }
            default
        }
    }

    private fun readLongSafe(
        context: Context,
        file: String,
        key: String,
        default: Long,
    ): Long {
        val prefs = openSharedPrefs(context, file) ?: return default
        return try {
            prefs.getLong(key, default)
        } catch (cce: ClassCastException) {
            Log.status(TAG, "corrupted long pref $file/$key; resetting to $default", cce)
            runCatching { prefs.edit { remove(key) } }
            default
        }
    }

    private fun writeSafe(
        context: Context,
        file: String,
        block: SharedPreferences.Editor.() -> Unit,
    ) {
        val prefs = openSharedPrefs(context, file) ?: return
        runCatching { prefs.edit(action = block) }
            .onFailure { Log.status(TAG, "failed to write pref file $file", it) }
    }

    private fun openSharedPrefs(
        context: Context,
        file: String,
    ): SharedPreferences? =
        runCatching {
            context.applicationContext.getSharedPreferences(file, Context.MODE_PRIVATE)
        }.getOrElse { err ->
            Log.status(TAG, "could not open SharedPreferences $file", err)
            null
        }

    private fun String.toSanitizedIdList(): List<String> = sanitizeIds(split(SEPARATOR))

    private fun sanitizeIds(ids: List<String>): List<String> =
        ids
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.length <= MAX_PIN_ID_LENGTH }
            .distinct()
            .take(MAX_PINNED)
            .toList()

    private const val TAG = "MaAuto.Prefs"
    private const val KEY_PINNED = "car_pinned_apps"
    private const val SEPARATOR = "\n"
    private const val MAX_PIN_ID_LENGTH = 256
    private const val MAX_REFUSED_ENTRIES = 128

    internal const val FILE_MESSAGING = "ma_auto_messaging"
    internal const val KEY_MESSAGING_CONSENT = "mirroring_consented"
    internal const val FILE_MUSIC_CAPTURE = "ma_auto_music_capture"
    internal const val KEY_MUSIC_CONSENT = "music_capture_consented"
    internal const val FILE_REFUSED_APPS = "ma_auto_refused_car_apps"
}
