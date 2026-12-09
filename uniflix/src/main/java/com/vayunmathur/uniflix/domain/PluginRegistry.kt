package com.vayunmathur.uniflix.domain

/** Outcome of resolving a title through the installed addon set. */
sealed interface ResolutionResult {
    /** A playable source, with the addon that supplied it. */
    data class Success(val source: VideoSource, val addonId: String) : ResolutionResult

    /** No addons installed or none enabled — UI links to the addon manager. */
    data object NoPluginsEnabled : ResolutionResult

    /** Every enabled addon failed; per-addon messages for the error badge. */
    data class AllFailed(
        val errorsByAddon: Map<String, String>,
        /** The original failures, so callers can tell authored provider reasons from raw exceptions. */
        val failuresByAddon: Map<String, Throwable> = emptyMap(),
    ) : ResolutionResult
}

/**
 * Resolution order over installed addons: the default first, then the rest by
 * priority. Pure (no Android) so fallback order is unit-testable.
 *
 * Each entry pairs the addon's stable id with its [StreamProvider]; the
 * registry tries them in order and records per-addon failures.
 */
class PluginRegistry(
    private val providers: List<Pair<String, StreamProvider>>,
    /**
     * Overall wall-clock budget for one resolution call ([resolve],
     * [alternates] or [servers]) across every fallback. Each JS engine
     * call is already bounded (30 s), so without this a Detail resolve
     * could wait 30 s per installed addon in sequence (four failing
     * addons = two minutes behind a spinner). 60 s allows one full
     * engine timeout plus one full fallback attempt; addons not reached
     * within the budget are reported as timed out ([resolve]) or
     * skipped ([alternates]/[servers]).
     */
    private val resolveBudgetMs: Long = DEFAULT_RESOLVE_BUDGET_MS,
) {
    val isEmpty: Boolean get() = providers.isEmpty()

    suspend fun resolve(
        tmdbId: Int,
        mediaType: MediaType,
        season: Int = 0,
        episode: Int = 0,
        server: String? = null,
        excludeAddonIds: Set<String> = emptySet(),
    ): ResolutionResult {
        if (providers.isEmpty()) return ResolutionResult.NoPluginsEnabled
        val errors = linkedMapOf<String, String>()
        val failures = linkedMapOf<String, Throwable>()
        val deadline = System.nanoTime() + resolveBudgetMs * NANOS_PER_MS
        for ((addonId, provider) in providers) {
            // A provider whose source just failed playback is skipped, not
            // retried: re-resolving it would mint the same dead session.
            if (addonId in excludeAddonIds) continue
            val remainingMs = (deadline - System.nanoTime()) / NANOS_PER_MS
            if (remainingMs <= 0) {
                val timeout = IllegalStateException(
                    "'${provider.name}' not tried: overall resolve budget of ${resolveBudgetMs}ms exhausted",
                )
                errors[addonId] = timeout.message ?: "timed out"
                failures[addonId] = timeout
                continue
            }
            val source = try {
                kotlinx.coroutines.withTimeout(remainingMs) {
                    provider.resolve(tmdbId, mediaType, season, episode, server)
                }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                val timeout = IllegalStateException(
                    "'${provider.name}' timed out after ${resolveBudgetMs}ms (overall resolve budget)",
                    e,
                )
                errors[addonId] = timeout.message ?: "timed out"
                failures[addonId] = timeout
                null
            } catch (e: Exception) {
                // CancellationException from the caller's scope must not be
                // swallowed as a per-addon failure.
                if (e is kotlinx.coroutines.CancellationException) throw e
                errors[addonId] = e.message ?: "Unknown error"
                failures[addonId] = e
                null
            } ?: continue
            return ResolutionResult.Success(source, addonId)
        }
        return ResolutionResult.AllFailed(errors, failures)
    }

    suspend fun alternates(
        tmdbId: Int,
        mediaType: MediaType,
        season: Int = 0,
        episode: Int = 0,
        maxTotal: Int = 20,
    ): List<VideoSource> {
        val out = mutableListOf<VideoSource>()
        val deadline = System.nanoTime() + resolveBudgetMs * NANOS_PER_MS
        for ((_, provider) in providers) {
            if (out.size >= maxTotal) break
            val remainingMs = (deadline - System.nanoTime()) / NANOS_PER_MS
            if (remainingMs <= 0) break
            val rest = try {
                kotlinx.coroutines.withTimeout(remainingMs) {
                    provider.alternates(tmdbId, mediaType, season, episode)
                }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                break
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            out += rest.take(maxTotal - out.size)
        }
        return out
    }

    suspend fun servers(): List<String> {
        val out = linkedSetOf<String>()
        val deadline = System.nanoTime() + resolveBudgetMs * NANOS_PER_MS
        for ((_, provider) in providers) {
            val remainingMs = (deadline - System.nanoTime()) / NANOS_PER_MS
            if (remainingMs <= 0) break
            try {
                kotlinx.coroutines.withTimeout(remainingMs) { out += provider.servers() }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                break
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // A failing provider contributes no servers; try the next.
            }
        }
        return out.toList()
    }

    /** Shared constants and helpers for PluginRegistry. */
    companion object {
        /** Two full JS-engine timeouts: default addon plus one fallback. */
        const val DEFAULT_RESOLVE_BUDGET_MS = 60_000L
        private const val NANOS_PER_MS = 1_000_000L
        /**
         * Orders enabled addon entities: the default id first, then priority.
         * Providers are built per-entity by [build]; unbuildable entries (bad
         * manifest cache) are skipped, not fatal.
         */
        fun ordered(
            entities: List<InstalledAddon>,
            defaultDbId: Long?,
            build: (InstalledAddon) -> StreamProvider?,
        ): PluginRegistry {
            // Defensive: a disabled addon never resolves, even when the
            // caller passed the full installed list (or the stored default
            // still points at a just-disabled addon).
            val enabled = entities.filter { it.enabled }
            val sorted = enabled.sortedWith(
                compareBy<InstalledAddon> { if (it.dbId == defaultDbId) 0 else 1 }
                    .thenBy { it.priority }
                    .thenBy { it.dbId },
            )
            return PluginRegistry(sorted.mapNotNull { entity ->
                val provider = runCatching { build(entity) }.getOrNull() ?: return@mapNotNull null
                entity.addonId to provider
            })
        }
    }
}

/** Minimal installed-addon view the registry needs (Room entity maps to this). */
data class InstalledAddon(
    val dbId: Long,
    val addonId: String,
    /** Disabled addons are filtered out by [PluginRegistry.ordered]. */
    val enabled: Boolean = true,
    val baseUrl: String,
    val name: String,
    val version: String = "",
    val priority: Int = 0,
    /** `http` for URL addons, `js` for installable JavaScript plugins. */
    val kind: String = AddonKind.HTTP,
    /** Full plugin file source; only set when [kind] is [AddonKind.JS]. */
    val jsSource: String = "",
    /** Per-addon settings JSON, passed to JS plugins as their resolve config. */
    val configJson: String = "{}",
)

/** Addon kinds: URL (Stremio HTTP) vs installable JavaScript plugin. */
object AddonKind {
    const val HTTP = "http"
    const val JS = "js"
}
