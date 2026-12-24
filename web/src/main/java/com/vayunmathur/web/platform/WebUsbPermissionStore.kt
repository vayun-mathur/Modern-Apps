package com.vayunmathur.web.platform

import android.content.Context
import com.vayunmathur.web.data.WebPrefs
import com.vayunmathur.web.domain.WebUsbPolicy

/** Backing storage for persisted (non-private) per-origin WebUSB device grants. */
internal interface WebUsbGrantStorage {
    fun read(): Map<String, Set<String>>
    fun write(grants: Map<String, Set<String>>)
}

/** Default [WebUsbGrantStorage] backed by `:web`'s single prefs owner ([WebPrefs]). */
internal class PrefsWebUsbGrantStorage(context: Context) : WebUsbGrantStorage {
    private val appContext = context.applicationContext
    override fun read(): Map<String, Set<String>> = WebPrefs.readWebUsbGrants(appContext)
    override fun write(grants: Map<String, Set<String>>) = WebPrefs.writeWebUsbGrants(appContext, grants)
}

/**
 * Per-origin WebUSB device permission store.
 *
 * Normal tabs persist `(origin -> deviceKeys)` grants via [WebUsbGrantStorage] (`WebPrefs`),
 * while private tabs keep strictly ephemeral in-memory grants scoped to their [sessionId]
 * that never read from or write to persistent storage.
 */
internal class WebUsbPermissionStore(
    private val storage: WebUsbGrantStorage,
) {
    constructor(context: Context) : this(PrefsWebUsbGrantStorage(context))

    private val lock = Any()
    private var normalGrants: MutableMap<String, MutableSet<String>>? = null
    private val privateGrants = mutableMapOf<String, MutableMap<String, MutableSet<String>>>()

    private fun normalMapLocked(): MutableMap<String, MutableSet<String>> {
        normalGrants?.let { return it }
        val loaded = mutableMapOf<String, MutableSet<String>>()
        storage.read().forEach { (origin, keys) ->
            val normalized = WebUsbPolicy.normalizeWebUsbOrigin(origin) ?: return@forEach
            if (keys.isNotEmpty()) {
                loaded.getOrPut(normalized) { mutableSetOf() }.addAll(keys)
            }
        }
        normalGrants = loaded
        return loaded
    }

    private fun persistNormalLocked(map: Map<String, Set<String>>) {
        storage.write(map.filterValues { it.isNotEmpty() }.mapValues { it.value.toSet() })
    }

    fun isGranted(
        origin: String,
        deviceKey: String,
        isPrivate: Boolean,
        sessionId: String = "",
    ): Boolean {
        val normalized = WebUsbPolicy.normalizeWebUsbOrigin(origin) ?: return false
        synchronized(lock) {
            return if (isPrivate) {
                privateGrants[sessionId]?.get(normalized)?.contains(deviceKey) == true
            } else {
                normalMapLocked()[normalized]?.contains(deviceKey) == true
            }
        }
    }

    fun grantedKeys(
        origin: String,
        isPrivate: Boolean,
        sessionId: String = "",
    ): Set<String> {
        val normalized = WebUsbPolicy.normalizeWebUsbOrigin(origin) ?: return emptySet()
        synchronized(lock) {
            return if (isPrivate) {
                privateGrants[sessionId]?.get(normalized)?.toSet().orEmpty()
            } else {
                normalMapLocked()[normalized]?.toSet().orEmpty()
            }
        }
    }

    fun grant(
        origin: String,
        deviceKey: String,
        isPrivate: Boolean,
        sessionId: String = "",
    ) {
        val normalized = WebUsbPolicy.normalizeWebUsbOrigin(origin) ?: return
        synchronized(lock) {
            if (isPrivate) {
                privateGrants
                    .getOrPut(sessionId) { mutableMapOf() }
                    .getOrPut(normalized) { mutableSetOf() }
                    .add(deviceKey)
            } else {
                val map = normalMapLocked()
                map.getOrPut(normalized) { mutableSetOf() }.add(deviceKey)
                persistNormalLocked(map)
            }
        }
    }

    fun revoke(
        origin: String,
        deviceKey: String,
        isPrivate: Boolean,
        sessionId: String = "",
    ) {
        val normalized = WebUsbPolicy.normalizeWebUsbOrigin(origin) ?: return
        synchronized(lock) {
            if (isPrivate) {
                val originMap = privateGrants[sessionId] ?: return
                val set = originMap[normalized] ?: return
                set.remove(deviceKey)
                if (set.isEmpty()) originMap.remove(normalized)
                if (originMap.isEmpty()) privateGrants.remove(sessionId)
            } else {
                val map = normalMapLocked()
                val set = map[normalized] ?: return
                if (set.remove(deviceKey)) {
                    if (set.isEmpty()) map.remove(normalized)
                    persistNormalLocked(map)
                }
            }
        }
    }

    fun clearOrigin(origin: String) {
        val normalized = WebUsbPolicy.normalizeWebUsbOrigin(origin) ?: return
        synchronized(lock) {
            val map = normalMapLocked()
            if (map.remove(normalized) != null) {
                persistNormalLocked(map)
            }
            privateGrants.values.forEach { it.remove(normalized) }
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
        @Volatile
        private var sharedInstance: WebUsbPermissionStore? = null

        fun shared(context: Context): WebUsbPermissionStore =
            sharedInstance ?: synchronized(this) {
                sharedInstance ?: WebUsbPermissionStore(context.applicationContext).also {
                    sharedInstance = it
                }
            }
    }
}
