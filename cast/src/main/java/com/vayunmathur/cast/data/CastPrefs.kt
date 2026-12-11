package com.vayunmathur.cast.data

import android.content.Context
import com.vayunmathur.cast.domain.CastDevice
import com.vayunmathur.cast.protocol.PairingGate
import com.vayunmathur.cast.protocol.VideoCodec
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DataStoreUtils
import java.util.UUID

private const val TAG = "CastPrefs"
private const val MIN_PORT = 1
private const val MAX_PORT = 65_535

/**
 * Single preferences owner for `:cast`.
 *
 * Persists the last chosen TV, this phone's random sender id, one long-term device key per paired
 * TV, per-TV demoted codecs, and whether the contextual notification-permission prompt has already
 * been shown. Everything is backed by [DataStoreUtils], which installs a
 * `ReplaceFileCorruptionHandler` returning empty preferences on storage corruption; every getter
 * below additionally validates persisted fields and falls back to documented defaults (`null`,
 * `false`, `emptySet()`, or a fresh random sender id) if stored values are malformed.
 *
 * Only the target is persisted, and deliberately not whether mirroring was active: screen-capture
 * consent is single-use and unreplayable, so liveness comes solely from the in-process session.
 */
object CastPrefs {
    private const val KEY_DEVICE_ID = "cast_target_id"
    private const val KEY_DEVICE_NAME = "cast_target_name"
    private const val KEY_DEVICE_HOST = "cast_target_host"
    private const val KEY_DEVICE_PORT = "cast_target_port"
    private const val KEY_SENDER_ID = "cast_sender_id"
    private const val KEY_ASKED_NOTIFICATIONS = "cast_asked_notifications"

    /**
     * Last selected target TV, or null when unset or corrupt.
     *
     * Uses suspending getters because the tile and service read this on cold start before
     * `DataStoreUtils`'s eager mirror has hydrated.
     */
    suspend fun target(context: Context): CastDevice? {
        val store = DataStoreUtils.getInstance(context)
        val id = store.getStringAwait(KEY_DEVICE_ID)?.takeIf { it.isNotBlank() } ?: return null
        val host = store.getStringAwait(KEY_DEVICE_HOST)?.takeIf { it.isNotBlank() } ?: return null
        // The receiver binds an ephemeral control port, so without a valid stored port the target
        // must be rediscovered.
        val port = store.getLongAwait(KEY_DEVICE_PORT)
            ?.takeIf { it in MIN_PORT..MAX_PORT }
            ?.toInt()
            ?: return null
        val name = store.getStringAwait(KEY_DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: host
        return CastDevice(
            id = id,
            friendlyName = name,
            host = host,
            port = port,
        )
    }

    suspend fun setTarget(
        context: Context,
        device: CastDevice,
    ) {
        if (device.id.isBlank() || device.host.isBlank() || device.port !in MIN_PORT..MAX_PORT) {
            Log.status(TAG, "refusing to persist invalid cast target")
            return
        }
        val store = DataStoreUtils.getInstance(context)
        store.setString(KEY_DEVICE_ID, device.id)
        store.setString(KEY_DEVICE_NAME, device.friendlyName)
        store.setString(KEY_DEVICE_HOST, device.host)
        store.setLong(KEY_DEVICE_PORT, device.port.toLong())
    }

    /**
     * A stable random id for this phone, generated once.
     *
     * Deliberately not a hardware identifier: it only tells a TV whether to show a pair code.
     * Re-read after writing so concurrent callers on a cold start agree on one id.
     */
    suspend fun senderId(context: Context): String {
        val store = DataStoreUtils.getInstance(context)
        store.getStringAwait(KEY_SENDER_ID)?.takeIf { it.isNotBlank() }?.let { return it }
        val id = UUID.randomUUID().toString()
        store.setString(KEY_SENDER_ID, id)
        return store.getStringAwait(KEY_SENDER_ID)?.takeIf { it.isNotBlank() } ?: id
    }

    /** The pairing key for [receiverId], or null when unpaired or corrupt. */
    suspend fun deviceKey(
        context: Context,
        receiverId: String,
    ): ByteArray? {
        if (receiverId.isBlank()) return null
        val key = DataStoreUtils.getInstance(context).getByteArrayAwait(deviceKeyName(receiverId))
        return key?.takeIf { it.size == PairingGate.DEVICE_KEY_BYTES }
    }

    suspend fun rememberDeviceKey(
        context: Context,
        receiverId: String,
        deviceKey: ByteArray,
    ) {
        if (receiverId.isBlank() || deviceKey.size != PairingGate.DEVICE_KEY_BYTES) {
            Log.status(TAG, "refusing to persist malformed device key for '$receiverId'")
            return
        }
        DataStoreUtils.getInstance(context).setByteArray(deviceKeyName(receiverId), deviceKey)
    }

    /**
     * Codecs that have already failed against [receiverId], so the next session skips them.
     *
     * Unrecognised entries are silently ignored so corrupt or downgraded values recover to an empty
     * set instead of throwing.
     */
    suspend fun demotedCodecs(
        context: Context,
        receiverId: String,
    ): Set<VideoCodec> {
        if (receiverId.isBlank()) return emptySet()
        val stored = DataStoreUtils.getInstance(context).getStringAwait(demotedName(receiverId))
            ?: return emptySet()
        return stored.split(',')
            .mapNotNull { name -> VideoCodec.entries.firstOrNull { it.name == name } }
            .toSet()
    }

    suspend fun demoteCodec(
        context: Context,
        receiverId: String,
        codec: VideoCodec,
    ) {
        if (receiverId.isBlank()) return
        val next = demotedCodecs(context, receiverId) + codec
        DataStoreUtils.getInstance(context)
            .setString(demotedName(receiverId), next.joinToString(",") { it.name })
    }

    /** Forget demoted codecs for [receiverId] on a fresh code pairing. */
    suspend fun clearDemotedCodecs(
        context: Context,
        receiverId: String,
    ) {
        if (receiverId.isBlank()) return
        DataStoreUtils.getInstance(context).setString(demotedName(receiverId), "")
    }

    /** Whether the contextual `POST_NOTIFICATIONS` prompt has already been shown once. */
    suspend fun hasAskedNotifications(context: Context): Boolean =
        DataStoreUtils.getInstance(context).getBooleanAwait(KEY_ASKED_NOTIFICATIONS, default = false)

    /** Record that the contextual `POST_NOTIFICATIONS` prompt has been shown. */
    suspend fun markNotificationsAsked(context: Context) {
        DataStoreUtils.getInstance(context).setBoolean(KEY_ASKED_NOTIFICATIONS, true)
    }

    private fun deviceKeyName(receiverId: String): String = "cast_paired_$receiverId"

    private fun demotedName(receiverId: String): String = "cast_demoted_codecs_$receiverId"
}
