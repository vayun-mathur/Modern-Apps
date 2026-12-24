package com.vayunmathur.web.platform

import android.content.Context
import com.vayunmathur.web.data.WebPrefs
import com.vayunmathur.web.domain.WebUsbPolicy

/** Backing storage for persisted (non-private) per-namespace, per-origin hardware API grants. */
internal interface WebHardwareGrantStorage {
    fun read(): Map<String, Map<String, Set<String>>>
    fun write(grants: Map<String, Map<String, Set<String>>>)
}

/** Default [WebHardwareGrantStorage] backed by `:web`'s single prefs owner ([WebPrefs]). */
internal class PrefsWebHardwareGrantStorage(context: Context) : WebHardwareGrantStorage {
    private val appContext = context.applicationContext
    override fun read(): Map<String, Map<String, Set<String>>> = WebPrefs.readWebHardwareGrants(appContext)
    override fun write(grants: Map<String, Map<String, Set<String>>>) =
        WebPrefs.writeWebHardwareGrants(appContext, grants)
}

/**
 * Per-namespace, per-origin hardware API permission store shared by WebSerial, WebHID,
 * Web Bluetooth, Web NFC, Web MIDI (and extensible to other per-origin web APIs).
 *
 * Normal tabs persist `(namespace -> origin -> keys)` via [WebHardwareGrantStorage] (`WebPrefs`),
 * cleared on Clear Site Data. Private tabs keep strictly ephemeral in-memory grants scoped to
 * their [sessionId] that never read from or write to persistent storage.
 */
internal class WebHardwarePermissionStore(
    private val storage: WebHardwareGrantStorage,
) {
    constructor(context: Context) : this(PrefsWebHardwareGrantStorage(context))

    private val lock = Any()
    private var normalGrants: MutableMap<String, MutableMap<String, MutableSet<String>>>? = null
    private val privateGrants =
        mutableMapOf<String, MutableMap<String, MutableMap<String, MutableSet<String>>>>()

    private fun normalMapLocked(): MutableMap<String, MutableMap<String, MutableSet<String>>> {
        normalGrants?.let { return it }
        val loaded = mutableMapOf<String, MutableMap<String, MutableSet<String>>>()
        storage.read().forEach { (ns, byOrigin) ->
            val targetNs = loaded.getOrPut(ns) { mutableMapOf() }
            byOrigin.forEach { (origin, keys) ->
                val normalized = WebUsbPolicy.normalizeWebUsbOrigin(origin) ?: return@forEach
                if (keys.isNotEmpty()) {
                    targetNs.getOrPut(normalized) { mutableSetOf() }.addAll(keys)
                }
            }
        }
        normalGrants = loaded
        return loaded
    }

    private fun persistNormalLocked(map: Map<String, Map<String, Set<String>>>) {
        val cleaned = map.mapValues { (_, byOrigin) ->
            byOrigin.filterValues { it.isNotEmpty() }.mapValues { it.value.toSet() }
        }.filterValues { it.isNotEmpty() }
        storage.write(cleaned)
    }

    fun isGranted(
        namespace: String,
        origin: String,
        key: String,
        isPrivate: Boolean,
        sessionId: String = "",
    ): Boolean {
        val normalized = WebUsbPolicy.normalizeWebUsbOrigin(origin) ?: return false
        synchronized(lock) {
            return if (isPrivate) {
                privateGrants[sessionId]?.get(namespace)?.get(normalized)?.contains(key) == true
            } else {
                normalMapLocked()[namespace]?.get(normalized)?.contains(key) == true
            }
        }
    }

    fun grantedKeys(
        namespace: String,
        origin: String,
        isPrivate: Boolean,
        sessionId: String = "",
    ): Set<String> {
        val normalized = WebUsbPolicy.normalizeWebUsbOrigin(origin) ?: return emptySet()
        synchronized(lock) {
            return if (isPrivate) {
                privateGrants[sessionId]?.get(namespace)?.get(normalized)?.toSet().orEmpty()
            } else {
                normalMapLocked()[namespace]?.get(normalized)?.toSet().orEmpty()
            }
        }
    }

    fun grant(
        namespace: String,
        origin: String,
        key: String,
        isPrivate: Boolean,
        sessionId: String = "",
    ) {
        val normalized = WebUsbPolicy.normalizeWebUsbOrigin(origin) ?: return
        synchronized(lock) {
            if (isPrivate) {
                privateGrants
                    .getOrPut(sessionId) { mutableMapOf() }
                    .getOrPut(namespace) { mutableMapOf() }
                    .getOrPut(normalized) { mutableSetOf() }
                    .add(key)
            } else {
                val map = normalMapLocked()
                map.getOrPut(namespace) { mutableMapOf() }
                    .getOrPut(normalized) { mutableSetOf() }
                    .add(key)
                persistNormalLocked(map)
            }
        }
    }

    fun revoke(
        namespace: String,
        origin: String,
        key: String,
        isPrivate: Boolean,
        sessionId: String = "",
    ) {
        val normalized = WebUsbPolicy.normalizeWebUsbOrigin(origin) ?: return
        synchronized(lock) {
            if (isPrivate) {
                val nsMap = privateGrants[sessionId]?.get(namespace) ?: return
                val set = nsMap[normalized] ?: return
                set.remove(key)
                if (set.isEmpty()) nsMap.remove(normalized)
            } else {
                val map = normalMapLocked()
                val nsMap = map[namespace] ?: return
                val set = nsMap[normalized] ?: return
                if (set.remove(key)) {
                    if (set.isEmpty()) nsMap.remove(normalized)
                    if (nsMap.isEmpty()) map.remove(namespace)
                    persistNormalLocked(map)
                }
            }
        }
    }

    fun clearOrigin(origin: String) {
        val normalized = WebUsbPolicy.normalizeWebUsbOrigin(origin) ?: return
        synchronized(lock) {
            val map = normalMapLocked()
            var changed = false
            val iter = map.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                if (entry.value.remove(normalized) != null) changed = true
                if (entry.value.isEmpty()) iter.remove()
            }
            if (changed) persistNormalLocked(map)
            privateGrants.values.forEach { nsMap ->
                nsMap.values.forEach { originMap -> originMap.remove(normalized) }
            }
        }
    }

    fun clearAll() {
        synchronized(lock) {
            val map = normalMapLocked()
            map.clear()
            persistNormalLocked(map)
            privateGrants.clear()
        }
    }

    fun clearPrivateSession(sessionId: String) {
        synchronized(lock) {
            privateGrants.remove(sessionId)
        }
    }

    companion object {
        const val NS_SERIAL = "serial"
        const val NS_HID = "hid"
        const val NS_BLUETOOTH = "bluetooth"
        const val NS_NFC = "nfc"
        const val NS_MIDI = "midi"
        const val NS_CLIPBOARD = "clipboard"

        @Volatile
        private var sharedInstance: WebHardwarePermissionStore? = null

        fun shared(context: Context): WebHardwarePermissionStore =
            sharedInstance ?: synchronized(this) {
                sharedInstance ?: WebHardwarePermissionStore(context.applicationContext).also {
                    sharedInstance = it
                }
            }
    }
}
