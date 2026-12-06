package com.vayunmathur.library.weartiles

import android.content.Context
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import androidx.concurrent.futures.CallbackToFutureAdapter
import com.google.common.util.concurrent.ListenableFuture
import com.vayunmathur.library.log.Log

/**
 * Shared Wear Tile shell for every Modern-Apps watch tile — the watch
 * equivalent of `MaWidget` for phone Glance widgets.
 *
 * A tile keeps only what is per-app: [loadSnapshot] reads the app's
 * wear-side store (the latest conduit-synced snapshot in app-private
 * storage) and maps it to a [TileSnapshot]; [previewSnapshot] supplies a
 * deterministic sample; [launchActivityName] is the watch entry activity
 * a tap opens. Timeline, freshness, resources versioning, layout and
 * failure fallback live here. Rendering never touches the network.
 *
 * Refresh: the system re-asks on [TileSnapshot.freshnessMillis], and the
 * wear store calls [requestUpdate] the moment a fresh snapshot lands.
 */
abstract class MaTileService : TileService() {

    /** Fully-qualified watch entry activity a tile tap opens. */
    protected abstract val launchActivityName: String

    /** Read the latest local wear snapshot; cheap, offline, may throw — failures render a fallback. */
    protected abstract fun loadSnapshot(context: Context): TileSnapshot

    /** Deterministic sample snapshot for tile previews and tests. */
    abstract fun previewSnapshot(): TileSnapshot

    protected open val logTag: String get() = this::class.simpleName ?: "MaTileService"

    @Suppress("TooGenericExceptionCaught")
    final override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val snapshot = try {
            loadSnapshot(this)
        } catch (e: Exception) {
            Log.error(logTag, "loadSnapshot failed", e)
            TileSnapshot.empty(previewSnapshot().appName)
        }
        val layout = TileLayout.build(snapshot, packageName, launchActivityName)
        val entry = TimelineBuilders.TimelineEntry.Builder().setLayout(
            LayoutElementBuilders.Layout.Builder().setRoot(layout).build(),
        ).build()
        val tile = TileBuilders.Tile.Builder()
            .setResourcesVersion(RESOURCES_VERSION)
            .setFreshnessIntervalMillis(snapshot.freshnessMillis)
            .setTileTimeline(TimelineBuilders.Timeline.Builder().addTimelineEntry(entry).build())
            .build()
        return CallbackToFutureAdapter.getFuture { it.set(tile); "MaTile" }
    }

    final override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> {
        val builder = ResourceBuilders.Resources.Builder().setVersion(RESOURCES_VERSION)
        val iconResId = try {
            loadSnapshot(this).iconResId
        } catch (_: Exception) {
            previewSnapshot().iconResId
        }
        if (iconResId != 0) {
            builder.addIdToImageMapping(
                TILE_ICON_RESOURCE_ID,
                ResourceBuilders.ImageResource.Builder()
                    .setAndroidResourceByResId(
                        ResourceBuilders.AndroidImageResourceByResId.Builder().setResourceId(iconResId).build(),
                    )
                    .build(),
            )
        }
        return CallbackToFutureAdapter.getFuture { it.set(builder.build()); "MaTileRes" }
    }

    companion object {
        const val RESOURCES_VERSION: String = "1"

        /** Ask the tile host to re-render [serviceClass] now (snapshot-change refresh). */
        fun requestUpdate(context: Context, serviceClass: Class<out TileService>) {
            runCatching { getUpdater(context).requestUpdate(serviceClass) }
        }
    }
}
