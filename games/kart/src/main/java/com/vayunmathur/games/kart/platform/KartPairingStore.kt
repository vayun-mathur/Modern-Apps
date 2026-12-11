package com.vayunmathur.games.kart.platform

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.byteArrayPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vayunmathur.e2ee.E2eeKeyStore
import com.vayunmathur.games.kart.domain.LanSanitizer
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private const val TAG = "KartPairingStore"

private val Context.kartIdentityStore by preferencesDataStore(
    name = "kart_identity",
    corruptionHandler =
        ReplaceFileCorruptionHandler { ex ->
            Log.error(TAG, "Kart identity DataStore corrupted; resetting to defaults", ex)
            emptyPreferences()
        },
)

/**
 * The phone's long-term identity store: its own ML-KEM identity and stable
 * host id, plus the remembered device keys the coded controller flow used.
 * LAN play is open now (no pairing), so the device keys are only ever read
 * back by the generic coded path, never written by a Kart join.
 *
 * Follows the cast/tv `PairingStore` shape (an [E2eeKeyStore] for
 * `PqcIdentity.loadOrCreate`, plus remembered device keys), with one deliberate
 * difference: keys live in their own `kart_identity` DataStore file, NOT in the
 * shared `datastore_default` that [AppBackupAgent] ships to cloud, and are
 * excluded from device transfer in `data_extraction_rules.xml`. Restoring
 * identity keys onto a different phone would let that phone impersonate this
 * one to an already-paired phone, with no code shown to give it away.
 *
 * Suspend getters throughout (never the snapshot): this is read on a cold
 * lobby start, where an eagerly-mirrored snapshot has not hydrated.
 */
class KartPairingStore(
    private val context: Context,
) : E2eeKeyStore {
    // --- E2eeKeyStore, for PqcIdentity.loadOrCreate ---

    override suspend fun getBytes(name: String): ByteArray? {
        if (name.isBlank()) return null
        return readSafely("identity key '$name'") {
            context.kartIdentityStore.data
                .map { it[byteArrayPreferencesKey("$IDENTITY_KEY_PREFIX$name")] }
                .first()
        }
    }

    override suspend fun setBytes(
        name: String,
        value: ByteArray,
        onlyIfAbsent: Boolean,
    ) {
        if (name.isBlank()) return
        writeSafely("identity key '$name'") {
            context.kartIdentityStore.edit { prefs ->
                val key = byteArrayPreferencesKey("$IDENTITY_KEY_PREFIX$name")
                if (onlyIfAbsent && prefs.contains(key)) return@edit
                prefs[key] = value
            }
        }
    }

    // --- remembered phones ---

    /** The device key for [senderId], or null when this phone has never paired. */
    suspend fun deviceKey(senderId: String): ByteArray? {
        val cleanId = LanSanitizer.sanitizeSenderId(senderId) ?: return null
        return readSafely("device key") {
            context.kartIdentityStore.data
                .map { it[byteArrayPreferencesKey(deviceKeyName(cleanId))] }
                .first()
        }
    }

    /** Loads all persisted per-sender device keys once on startup so callbacks never block. */
    suspend fun loadAllDeviceKeys(): Map<String, ByteArray> =
        readSafely("all device keys") {
            val prefs = context.kartIdentityStore.data.first()
            prefs
                .asMap()
                .entries
                .asSequence()
                .filter { it.key.name.startsWith(PAIRED_KEY_PREFIX) }
                .mapNotNull { (key, value) ->
                    val cleanId =
                        LanSanitizer.sanitizeSenderId(key.name.removePrefix(PAIRED_KEY_PREFIX))
                            ?: return@mapNotNull null
                    val bytes = (value as? ByteArray)?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    cleanId to bytes.copyOf()
                }.take(LanSanitizer.MAX_DEVICE_KEYS)
                .toMap()
        }.orEmpty()

    suspend fun remember(
        senderId: String,
        deviceKey: ByteArray,
    ) {
        val cleanId = LanSanitizer.sanitizeSenderId(senderId)
        if (cleanId == null || deviceKey.isEmpty()) {
            Log.status(TAG, "refusing to store device key for invalid senderId or empty key")
            return
        }
        writeSafely("device key") {
            context.kartIdentityStore.edit { prefs ->
                val targetKey = byteArrayPreferencesKey(deviceKeyName(cleanId))
                if (!prefs.contains(targetKey)) {
                    val existingCount =
                        prefs.asMap().keys.count { it.name.startsWith(PAIRED_KEY_PREFIX) }
                    if (existingCount >= LanSanitizer.MAX_DEVICE_KEYS) {
                        Log.status(TAG, "device key store full; ignoring new pairing key")
                        return@edit
                    }
                }
                prefs[targetKey] = deviceKey.copyOf()
            }
        }
    }

    /**
     * This phone's own stable id, generated once.
     *
     * Not derived from the ML-KEM bundle: the id is published in the mDNS
     * record, and a public identifier derived from a key is one more thing to
     * have to think about. A random id says nothing.
     */
    suspend fun deviceId(): String {
        val existing =
            readSafely("device id") {
                context.kartIdentityStore.data
                    .map { it[stringPreferencesKey(KEY_DEVICE_ID)] }
                    .first()
            }?.takeIf { it.isNotBlank() }
        if (existing != null) return existing
        val id =
            java.util.UUID
                .randomUUID()
                .toString()
        writeSafely("device id") {
            context.kartIdentityStore.edit { prefs ->
                val key = stringPreferencesKey(KEY_DEVICE_ID)
                if (!prefs.contains(key)) {
                    prefs[key] = id
                }
            }
        }
        // Re-read, so two hosts starting at once agree on which id won.
        return readSafely("device id") {
            context.kartIdentityStore.data
                .map { it[stringPreferencesKey(KEY_DEVICE_ID)] }
                .first()
        }?.takeIf { it.isNotBlank() } ?: id
    }

    private suspend fun <T> readSafely(
        label: String,
        block: suspend () -> T,
    ): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.error(TAG, "Could not read $label from identity store", e)
            null
        } catch (e: ClassCastException) {
            Log.error(TAG, "Corrupt entry for $label in identity store", e)
            null
        }

    private suspend fun writeSafely(
        label: String,
        block: suspend () -> Unit,
    ) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.error(TAG, "Could not persist $label to identity store", e)
        }
    }

    private fun deviceKeyName(senderId: String): String = "$PAIRED_KEY_PREFIX$senderId"

    private companion object {
        const val KEY_DEVICE_ID = "kart_device_id"
        const val IDENTITY_KEY_PREFIX = "kart_"
        const val PAIRED_KEY_PREFIX = "kart_paired_"
    }
}
