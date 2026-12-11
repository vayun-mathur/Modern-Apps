package com.vayunmathur.photos.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.library.map.CameraState
import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.library.map.GestureOptions
import com.vayunmathur.library.map.MapOptions
import com.vayunmathur.library.map.VectorMap
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.ConnectivityMonitor
import com.vayunmathur.photos.data.Photo
import com.vayunmathur.photos.domain.framedCameraPosition
import com.vayunmathur.photos.platform.GalleryViewModel
import com.vayunmathur.photos.platform.ImageLoader
import com.vayunmathur.photos.platform.PhotoMapViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.withContext

/**
 * Pointer-input gate for the persistent basemap host.
 *
 * The host sits behind the NavDisplay, so hit testing reaches it whenever
 * the scene above does not consume an event. While the Map route is on top
 * ([active]) the host must receive every pan/zoom/tap the overlay leaves
 * alone, so the gate is open. While any other route covers the host, the
 * gate consumes everything that reaches it instead: a covered map must
 * never pan invisibly under the Gallery (or any sibling) because an empty
 * area of that route's scaffold did not consume the drag.
 */
internal fun Modifier.photosMapInputGate(active: Boolean): Modifier =
    if (active) {
        this
    } else {
        pointerInput(Unit) {
            // Initial pass: this gate sits outside the map's own gesture
            // detectors in the host's modifier chain, and detectors read
            // the Main pass — consuming here is what makes them stand down
            // (a Main-pass consume would run after they already tracked
            // the drag).
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).consume()
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { change -> change.consume() }
                } while (event.changes.any { change -> change.pressed })
            }
        }
    }

/** Minimum gap between re-clustering passes while the camera keeps moving. */
private const val CLUSTER_THROTTLE_MS = 200L

/**
 * State shared between the persistent [PhotosMapHost] and the Map route's
 * overlay (selected-cluster strip). Hoisted to the navigation host so the
 * basemap surface, its camera and the cluster selection all survive leaving
 * and returning to the Map tab: the surface is never disposed by a tab
 * switch, so returning shows the last presented frame immediately instead
 * of a blank surface re-creating its renderer and re-fetching tiles.
 */
class PhotosMapState internal constructor(val cameraState: CameraState) {
    /** The cluster whose photo strip the Map route shows, or null. */
    var selectedCluster: MapCluster? by mutableStateOf(null)

    /** True once the Map tab has been shown; the host composes from then on. */
    var everOpened: Boolean by mutableStateOf(false)

    /** True once the camera has been framed on the located photos for this process. */
    var initialFramingDone: Boolean by mutableStateOf(false)
}

/**
 * The one persistent Photos basemap: composed by the navigation host behind
 * the NavDisplay (which is given a transparent container while this host is
 * alive) and never disposed by sibling tab switches. Only the Map route's
 * overlay (scaffold, bottom bar, selected-cluster strip) lives in the
 * NavDisplay; every other route paints its own opaque scaffold over this
 * host. The renderer draws on demand, so an idle covered map costs its GPU
 * buffers but no frames.
 */
@Composable
fun PhotosMapHost(
    state: PhotosMapState,
    galleryViewModel: GalleryViewModel,
    photoMapViewModel: PhotoMapViewModel,
    modifier: Modifier = Modifier,
) {
    val photos by galleryViewModel.photos.collectAsState()

    // Prepare raw GPS positions
    val positions = remember(photos) {
        photos.mapNotNull { photo ->
            val lat = photo.lat
            val lon = photo.long
            if (lat != null && lon != null) (lat to lon) to photo else null
        }
    }

    val cameraState = state.cameraState

    // Seed the process-wide connectivity monitor (same pattern as
    // library:network's rememberIsOnline) so the StateFlow passed to
    // VectorMap below reports validated internet rather than its
    // never-started false default, which would pin the renderer to its
    // (initially empty) tile cache forever.
    val context = LocalContext.current
    remember(context) { ConnectivityMonitor.start(context); true }

    // Clusters managed by VM (CPU-bound generation on Dispatchers.Default)
    val generatedClusters by photoMapViewModel.generatedClusters.collectAsState()

    val dpsize = LocalWindowInfo.current.containerDpSize

    // Open framed on the located photos, once per process. The library
    // default camera is the whole world at (0, 0), whose low-zoom tiles are
    // the largest bodies in the archive: a cold open on it streamed the
    // whole planet before anything recognisable appeared. A direct jump
    // (not animateTo) keeps the renderer from fetching every intermediate
    // zoom on the way. Later photo syncs do not reframe — the camera is
    // the user's from here on.
    LaunchedEffect(positions, dpsize) {
        if (state.initialFramingDone) return@LaunchedEffect
        val points = positions.map { (gps, _) -> GeoPoint(gps.second, gps.first) }
        framedCameraPosition(points, dpsize.width.value.toDouble(), dpsize.height.value.toDouble())
            ?.let { framed ->
                cameraState.position = framed
                state.initialFramingDone = true
            }
    }

    // Driven by camera movement rather than a fixed 200 ms tick, so an idle map
    // does no work. Projection is pure maths over immutable captured values,
    // so the pass is safe off the main thread. conflate plus the trailing
    // delay throttle a continuous pan to one pass per interval.
    LaunchedEffect(positions, dpsize) {
        snapshotFlow { cameraState.projection }
            .filterNotNull()
            .conflate()
            .collect { projection ->
                val rawLocations = withContext(Dispatchers.Default) {
                    positions.mapNotNull { (gps, photo) ->
                        val geo = GeoPoint(gps.second, gps.first)
                        val dpOffset = projection.screenLocationFromPosition(geo)
                        val visible = dpOffset.x.value > 0 && dpOffset.y.value > 0 &&
                            dpOffset.x < dpsize.width && dpOffset.y < dpsize.height
                        if (visible) Triple(dpOffset, geo, photo) else null
                    }
                }
                photoMapViewModel.regenerateClusters(rawLocations, 50.dp)
                delay(CLUSTER_THROTTLE_MS)
            }
    }

    LaunchedEffect(generatedClusters) {
        state.selectedCluster = state.selectedCluster?.let { current ->
            generatedClusters.find { current.coverPhoto.id in it.allPhotos.map(Photo::id) }
        }
    }

    VectorMap(
        cameraState = cameraState,
        modifier = modifier,
        options = MapOptions(gestureOptions = GestureOptions.TiltLocked),
        onMapClick = { state.selectedCluster = null },
        // Live online signal for the renderer's tile policy, and the themed
        // message when the renderer cannot start at all: without a fallback
        // that failure was a silent flat rectangle with only the Compose
        // cluster markers visible. Photos depends on :library:network for
        // exactly this (the renderer's NativeHttpBridge lives there); the
        // gallery's own content remains local photos.
        online = ConnectivityMonitor.isOnline,
        fallback = { PhotosMapFallback(it) },
    ) {
        // Chips are centre-anchored, which is a deliberate 25 dp shift: this used to
        // offset a 50 dp chip by the raw projected point, so every cluster was drawn
        // down and right of the place it described.
        generatedClusters.forEach { cluster ->
            MapMarker(cluster.position) {
                Box(
                    Modifier
                        .size(50.dp)
                        .background(Color.White, shape = MaterialTheme.shapes.small)
                        .padding(2.dp)
                ) {
                    ImageLoader.PhotoItem(cluster.coverPhoto, Modifier.fillMaxSize()) {
                        state.selectedCluster = cluster
                    }
                    if (cluster.count > 1) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 8.dp, y = (-8).dp)
                                .size(22.dp)
                                .background(Color.Red, CircleShape)
                                .border(1.dp, Color.White, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = cluster.count.toString(),
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}
