package com.vayunmathur.library.log

import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap

/**
 * Lightweight SPI allowing apps and shared libraries to contribute small,
 * PII-free diagnostic sections to `rageshake.zip` (`extras/<name>.txt`)
 * without taking any dependency on `:library:rageshake`.
 *
 * Also tracks process start time so reports include app uptime.
 */
object RageshakeContributors {
    const val MAX_ENTRY_CHARS = 32 * 1024
    private val SAFE_NAME = Regex("[^a-zA-Z0-9._-]")

    private val providers = ConcurrentHashMap<String, () -> String?>()

    @Volatile
    private var processStartWallMs: Long = System.currentTimeMillis()

    /** Record cold-start timestamp (called once from [MaInitProvider]). */
    fun markProcessStart(nowMillis: Long = System.currentTimeMillis()) {
        processStartWallMs = nowMillis
    }

    /** Milliseconds elapsed since process start. */
    fun uptimeMs(nowMillis: Long = System.currentTimeMillis()): Long =
        (nowMillis - processStartWallMs).coerceAtLeast(0L)

    /**
     * Register a diagnostic [provider] under [name]. Replacing an existing
     * name overwrites the previous provider. Providers must be fast, non-UI,
     * and never include user content or credentials.
     */
    fun register(
        name: String,
        provider: () -> String?,
    ) {
        val safe = sanitizeName(name) ?: return
        providers[safe] = provider
    }

    /** Remove a previously registered contributor. */
    fun unregister(name: String) {
        val safe = sanitizeName(name) ?: return
        providers.remove(safe)
    }

    /**
     * Invoke every registered contributor best-effort and return sorted
     * `name -> text` entries (non-blank, length-capped). Never throws.
     */
    fun collectAll(): Map<String, String> {
        val out = TreeMap<String, String>()
        for ((name, provider) in providers) {
            val value =
                runCatching { provider() }
                    .getOrElse { e -> "contributor_error: ${e.javaClass.simpleName}: ${e.message ?: ""}" }
                    ?.trim()
            if (!value.isNullOrEmpty()) {
                val capped =
                    if (value.length > MAX_ENTRY_CHARS) {
                        value.take(MAX_ENTRY_CHARS) + "\n...[truncated]\n"
                    } else {
                        value + "\n"
                    }
                out[name] = capped
            }
        }
        return out
    }

    internal fun sanitizeName(name: String): String? {
        val cleaned = SAFE_NAME.replace(name.trim(), "_").trim('.', '_')
        return cleaned.take(48).ifEmpty { null }
    }

    internal fun clearForTest() {
        providers.clear()
    }
}
