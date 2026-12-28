package com.vayunmathur.games.kart.platform

import android.content.res.AssetManager
import com.vayunmathur.games.kart.util.KartNative
import com.vayunmathur.library.log.Log
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Loads any bundled glTF 2.0 (`.glb`) vehicle or driver models from `assets/models/`
 * into `kart_engine` via JNI.
 *
 * Best-effort & seamless: when `assets/models/` is absent or omits a particular driver/kart,
 * the native engine automatically falls back to its stylized procedural 3D meshes.
 */
object KartAssets {
    /** Asset subdirectory scanned for `.glb` models. */
    const val MODELS_DIR = "models"

    private const val TAG = "KartAssets"
    private val loaded = AtomicBoolean(false)

    /**
     * Scan `assets/models/` once per process and register every `.glb` model with `kart_engine`.
     * Safe to invoke from a background thread; returns the number of models registered.
     */
    fun loadBundledModels(assets: AssetManager): Int {
        if (!KartNative.isAvailable) return 0
        if (!loaded.compareAndSet(false, true)) return 0
        return loadFromAssets(assets)
    }

    /** Uncached loader for direct unit testing. */
    internal fun loadFromAssets(assets: AssetManager): Int {
        if (!KartNative.isAvailable) return 0
        val entries =
            try {
                assets.list(MODELS_DIR)?.filter { it.endsWith(".glb", ignoreCase = true) }.orEmpty()
            } catch (e: IOException) {
                Log.status(TAG, "no bundled models directory - procedural fallback (${e.message})")
                return 0
            }
        var count = 0
        for (fileName in entries) {
            val assetPath = "$MODELS_DIR/$fileName"
            try {
                val bytes = assets.open(assetPath).use { it.readBytes() }
                if (KartNative.registerGlbAsset(fileName, bytes)) {
                    count += 1
                }
            } catch (e: IOException) {
                Log.status(TAG, "skipped model $assetPath (${e.message})")
            }
        }
        return count
    }

    /** Reset one-shot guard for tests. */
    internal fun resetForTest() {
        loaded.set(false)
    }
}
