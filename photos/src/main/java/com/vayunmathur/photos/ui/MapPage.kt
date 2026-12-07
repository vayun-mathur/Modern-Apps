package com.vayunmathur.photos.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.MapUnavailableMessage
import com.vayunmathur.library.ui.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.photos.ui.NavigationBar
import com.vayunmathur.photos.Route
import com.vayunmathur.photos.data.Photo
import com.vayunmathur.photos.platform.GalleryViewModel
import com.vayunmathur.photos.platform.ImageLoader
import com.vayunmathur.photos.platform.PhotoMapViewModel
import com.vayunmathur.photos.platform.pushPhoto
import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.library.map.MapRenderState
import com.vayunmathur.library.map.rememberCameraState

// Helper class to hold cluster data
/** Immutable value describing map cluster. */
data class MapCluster(
    /**
     * Geographic, not screen space. The marker layer places itself from the live camera, so
     * a cluster's position no longer goes stale between re-clustering passes and there is
     * nothing to re-project per frame.
     */
    val position: GeoPoint,
    val coverPhoto: Photo,
    val allPhotos: List<Photo>,
    val count: Int,
)

/**
 * The Map route's overlay: bottom bar and the selected cluster's photo
 * strip. The basemap itself is not composed here — it is the persistent
 * [PhotosMapHost] the navigation host keeps behind the NavDisplay, so
 * leaving and returning to this tab never disposes the map surface.
 *
 * Deliberately NOT an AppScaffold: a scaffold paints a full-size Surface
 * over its whole content area, and that surface absorbs every pointer
 * event — over a behind-the-NavDisplay host it ate all pan/zoom/tap
 * gestures before they could reach the map (the map rendered but could
 * not be panned or zoomed). This overlay is a plain Box that only draws
 * (and only consumes touches on) the strip and the bottom bar itself, so
 * every other touch falls through to the host's map. The bottom bar
 * claims the navigation-bar inset itself, as it did in the scaffold's
 * bottomBar slot.
 *
 * Composed standalone (previews/tests) it renders its own host inline, so
 * the page is complete without the navigation host.
 */
@Composable
fun MapPage(
    backStack: NavBackStack<Route>,
    galleryViewModel: GalleryViewModel,
    photoMapViewModel: PhotoMapViewModel,
    mapState: PhotosMapState? = null,
) {
    val localCamera = rememberCameraState()
    val state = mapState ?: remember(localCamera) { PhotosMapState(localCamera) }

    Box(Modifier.fillMaxSize()) {
        if (mapState == null) {
            PhotosMapHost(state, galleryViewModel, photoMapViewModel, Modifier.fillMaxSize())
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            state.selectedCluster?.let { selectedCluster ->
                Surface(color = MaterialTheme.colorScheme.background) {
                    LazyRow(
                        Modifier.height(100.dp).padding(vertical = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item {
                            Spacer(Modifier.padding(8.dp))
                        }
                        items(selectedCluster.allPhotos, key = { it.id }, contentType = { "photo_thumbnail" }) {
                            ImageLoader.PhotoItem(it, Modifier.fillMaxHeight().aspectRatio(1f)) {
                                backStack.pushPhoto(Route.PhotoPage(it.id, com.vayunmathur.photos.domain.PhotoSource.MapCluster(selectedCluster.coverPhoto.id)))
                            }
                        }
                        item {
                            Spacer(Modifier.padding(8.dp))
                        }
                    }
                }
            }
            NavigationBar(Route.Map, backStack)
        }
    }
}

/**
 * What the Photos map shows when the vector-map renderer cannot start (missing
 * native library, or Vulkan/bridge failure at create). Factored out of the
 * `VectorMap` fallback lambda so unit tests can compose it directly —
 * Robolectric never fires the TextureView surface callback that would flip
 * the renderer to [MapRenderState.Unavailable] on a real device.
 */
@Composable
@Suppress("UNUSED_PARAMETER")
internal fun PhotosMapFallback(state: MapRenderState.Unavailable) {
    // The reason (library missing vs start failed) is a developer
    // distinction logged under MapRenderer; neither is user-actionable,
    // so both get the same themed message, as MapUnavailableMessage intends.
    MapUnavailableMessage()
}
