package com.vayunmathur.library.weartiles

import android.content.Context
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Shared Wear Tile shell for every Modern-Apps watch tile — the watch
 * equivalent of `MaWidget` for phone Glance widgets.
 *
 * A tile keeps only what is per-app: [loadSnapshot] reads the app's
 * wear-side store (the latest conduit-synced snapshot in app-private
 * storage) and maps it to a [TileSnapshot]; [previewSnapshot] supplies a
 * deterministic sample; [launchActivityName] is the exported entry activity
 * a tap opens. Timeline, freshness, resources versioning, layout and
 * failure fallback live here. Rendering never touches the network and
 * [loadSnapshot] runs off the main thread on [Dispatchers.IO].
 *
 * Refresh: the system re-asks on [TileSnapshot.freshnessMillis], and the
 * wear store calls [requestUpdate] the moment a fresh snapshot lands.
 */
abstract class MaTileService : TileService() {
    /** Fully-qualified exported entry activity a tile tap opens. */
    abstract val launchActivityName: String

    /** Read the latest local wear snapshot; cheap, offline, runs on IO — failures render a fallback. */
    protected abstract fun loadSnapshot(context: Context): TileSnapshot

    /** Deterministic sample snapshot for tile previews and tests. */
    abstract fun previewSnapshot(): TileSnapshot

    protected open val logTag: String get() = this::class.simpleName ?: "MaTileService"

    protected open val ioDispatcher: CoroutineDispatcher get() = Dispatchers.IO

    private val serviceJob = SupervisorJob()
    private val serviceScope by lazy { CoroutineScope(serviceJob + ioDispatcher) }

    override fun onDestroy() {
        serviceJob.cancel()
        super.onDestroy()
    }

    @Suppress("TooGenericExceptionCaught")
    final override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> =
        CallbackToFutureAdapter.getFuture { completer ->
            val job =
                serviceScope.launch {
                    val snapshot =
                        try {
                            loadSnapshot(this@MaTileService)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.error(logTag, "loadSnapshot failed", e)
                            TileSnapshot.empty(previewSnapshot().appName)
                        }
                    ensureActive()
                    completer.set(buildTile(snapshot, packageName, launchActivityName))
                }
            job.invokeOnCompletion { cause ->
                when {
                    cause is CancellationException -> completer.setCancelled()
                    cause != null -> completer.setException(cause)
                }
            }
            completer.addCancellationListener({ job.cancel() }, Runnable::run)
            "MaTile"
        }

    final override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> {
        val resources = buildResources(requestParams.version)
        return CallbackToFutureAdapter.getFuture {
            it.set(resources)
            "MaTileRes"
        }
    }

    /** Shared tile resource-versioning, builder and update helpers. */
    companion object {
        const val RESOURCES_VERSION_NONE: String = "none"
        const val RESOURCES_VERSION_PREFIX: String = "icon_"

        /** Version string keyed on [iconResId] so icon changes invalidate the host's resource cache. */
        fun resourcesVersionFor(iconResId: Int): String =
            if (iconResId != 0) "$RESOURCES_VERSION_PREFIX$iconResId" else RESOURCES_VERSION_NONE

        /** Parse an Android drawable id encoded by [resourcesVersionFor]; returns 0 if absent or malformed. */
        fun iconResIdFromResourcesVersion(version: String?): Int {
            if (version.isNullOrEmpty() || !version.startsWith(RESOURCES_VERSION_PREFIX)) return 0
            return version.removePrefix(RESOURCES_VERSION_PREFIX).toIntOrNull()?.takeIf { it != 0 } ?: 0
        }

        /** Build a [TileBuilders.Tile] from one resolved [TileSnapshot]. */
        fun buildTile(
            snapshot: TileSnapshot,
            packageName: String,
            launchActivityName: String,
        ): TileBuilders.Tile {
            val layout = TileLayout.build(snapshot, packageName, launchActivityName)
            val entry =
                TimelineBuilders.TimelineEntry
                    .Builder()
                    .setLayout(
                        LayoutElementBuilders.Layout
                            .Builder()
                            .setRoot(layout)
                            .build(),
                    ).build()
            return TileBuilders.Tile
                .Builder()
                .setResourcesVersion(resourcesVersionFor(snapshot.iconResId))
                .setFreshnessIntervalMillis(snapshot.freshnessMillis.coerceAtLeast(0L))
                .setTileTimeline(
                    TimelineBuilders.Timeline
                        .Builder()
                        .addTimelineEntry(entry)
                        .build(),
                ).build()
        }

        /** Build [ResourceBuilders.Resources] directly from the requested [version] string. */
        fun buildResources(version: String?): ResourceBuilders.Resources {
            val iconResId = iconResIdFromResourcesVersion(version)
            val resolvedVersion = if (!version.isNullOrEmpty()) version else RESOURCES_VERSION_NONE
            val builder = ResourceBuilders.Resources.Builder().setVersion(resolvedVersion)
            if (iconResId != 0) {
                builder.addIdToImageMapping(
                    TILE_ICON_RESOURCE_ID,
                    ResourceBuilders.ImageResource
                        .Builder()
                        .setAndroidResourceByResId(
                            ResourceBuilders.AndroidImageResourceByResId
                                .Builder()
                                .setResourceId(iconResId)
                                .build(),
                        ).build(),
                )
            }
            return builder.build()
        }

        /** Ask the tile host to re-render [serviceClass] now (snapshot-change refresh). */
        fun requestUpdate(
            context: Context,
            serviceClass: Class<out TileService>,
        ) {
            runCatching { getUpdater(context.applicationContext).requestUpdate(serviceClass) }
                .onFailure {
                    runCatching {
                        Log.status("MaTileService", "requestUpdate failed for ${serviceClass.simpleName}", it)
                    }
                }
        }
    }
}
