package com.vayunmathur.photos.platform

import android.app.Application
import android.location.Address
import android.location.Geocoder
import android.os.Build
import com.vayunmathur.library.log.Log
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.photos.data.Photo
import com.vayunmathur.photos.ui.MapCluster
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * ViewModel for the photos map screen.
 *
 * Owns:
 *  - CPU-bound clustering of projected photo positions on Dispatchers.Default
 *  - reverse-geocoded country names with a bounded LRU cache
 *
 * The actual MapLibre camera/projection state stays in the Composable since it
 * is inherently UI-bound. The Composable feeds projected positions to
 * [regenerateClusters] which performs the work off the main thread.
 */
class PhotoMapViewModel(application: Application) : AndroidViewModel(application) {

    private val _generatedClusters = MutableStateFlow<List<MapCluster>>(emptyList())
    val generatedClusters: StateFlow<List<MapCluster>> = _generatedClusters.asStateFlow()

    private val _countryNames = MutableStateFlow<Map<Long, String>>(emptyMap())
    val countryNames: StateFlow<Map<Long, String>> = _countryNames.asStateFlow()

    private val pendingCountryRequests = mutableSetOf<Long>()
    private var clusterJob: Job? = null

    // Bounded LRU cache for resolved location labels keyed by lat/long bucket so
    // that nearby photos share a cached result.
    private val countryCache = object : LinkedHashMap<String, String>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean =
            size > 128
    }

    private val geocoder by lazy { Geocoder(application) }

    /**
     * Run greedy clustering on the projected positions. The composable passes each photo's
     * already-projected screen offset *and* its geographic position: grouping is a
     * screen-space question ("do these two chips overlap?") but [MapCluster.position] is a
     * geographic anchor, since the marker layer places itself from the live camera rather
     * than from a position baked in at clustering time.
     */
    fun regenerateClusters(
        items: List<Triple<DpOffset, GeoPoint, Photo>>,
        threshold: Dp = 50.dp,
    ) {
        clusterJob?.cancel()
        clusterJob = viewModelScope.launch(Dispatchers.Default) {
            val result = clusterPhotos(items, threshold)
            _generatedClusters.value = result
        }
    }

    /**
     * Request reverse-geocoding for a photo. Results are deduplicated and cached
     * across photos using a coarse lat/long key, bounded by [GEOCODER_TIMEOUT_MS]
     * so offline / non-GMS devices fall back promptly to formatted coordinates
     * instead of staying stuck on "Detecting…".
     */
    fun requestCountryName(photoId: Long, lat: Double, long: Double) {
        if (_countryNames.value.containsKey(photoId)) return
        if (!isValidCoordinates(lat, long)) {
            _countryNames.update { it + (photoId to UNKNOWN_LOCATION) }
            return
        }
        val key = bucketKey(lat, long)
        synchronized(countryCache) {
            countryCache[key]?.let { cached ->
                _countryNames.update { it + (photoId to cached) }
                return
            }
            if (!pendingCountryRequests.add(photoId)) return
        }
        viewModelScope.launch {
            try {
                val (resolved, cacheable) = resolveLocationLabel(lat, long)
                if (cacheable) {
                    synchronized(countryCache) {
                        countryCache[key] = resolved
                    }
                }
                _countryNames.update { it + (photoId to resolved) }
            } finally {
                synchronized(countryCache) {
                    pendingCountryRequests.remove(photoId)
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun resolveLocationLabel(lat: Double, long: Double): Pair<String, Boolean> {
        if (!isValidCoordinates(lat, long)) return UNKNOWN_LOCATION to false
        val fallback = formatCoordinates(lat, long)
        if (!Geocoder.isPresent()) return fallback to false
        val address = withTimeoutOrNull(GEOCODER_TIMEOUT_MS) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine<Address?> { cont ->
                    try {
                        geocoder.getFromLocation(
                            lat,
                            long,
                            1,
                            object : Geocoder.GeocodeListener {
                                override fun onGeocode(addresses: MutableList<Address>) {
                                    if (cont.isActive) cont.resume(addresses.firstOrNull())
                                }

                                override fun onError(errorMessage: String?) {
                                    if (cont.isActive) cont.resume(null)
                                }
                            },
                        )
                    } catch (e: IllegalArgumentException) {
                        Log.status(TAG, "geocoder listener failed", e)
                        if (cont.isActive) cont.resume(null)
                    } catch (e: SecurityException) {
                        Log.status(TAG, "geocoder listener failed", e)
                        if (cont.isActive) cont.resume(null)
                    } catch (e: IllegalStateException) {
                        Log.status(TAG, "geocoder listener failed", e)
                        if (cont.isActive) cont.resume(null)
                    }
                }
            } else {
                withContext(Dispatchers.IO) {
                    try {
                        geocoder.getFromLocation(lat, long, 1)?.firstOrNull()
                    } catch (e: IOException) {
                        Log.status(TAG, "geocoder failed", e)
                        null
                    } catch (e: IllegalArgumentException) {
                        Log.status(TAG, "geocoder failed", e)
                        null
                    }
                }
            }
        }
        val label = formatAddressLabel(address)
        return if (label != null) label to true else fallback to false
    }

    private fun bucketKey(lat: Double, long: Double): String {
        // 0.01 degrees ~ 1km; coarse enough to share lookups for nearby photos.
        val l = (lat * 100).toInt()
        val lo = (long * 100).toInt()
        return "$l,$lo"
    }

    /** Shared constants and helpers for PhotoMapViewModel. */
    companion object {
        private const val TAG = "PhotoMapViewModel"
        private const val GEOCODER_TIMEOUT_MS = 2_500L
        internal const val UNKNOWN_LOCATION = "Unknown"

        internal fun isValidCoordinates(lat: Double, long: Double): Boolean =
            lat.isFinite() && long.isFinite() && lat in -90.0..90.0 && long in -180.0..180.0

        internal fun formatAddressLabel(address: Address?): String? {
            if (address == null) return null
            val parts = listOfNotNull(
                address.locality?.takeIf { it.isNotBlank() },
                address.adminArea?.takeIf { it.isNotBlank() },
                address.countryName?.takeIf { it.isNotBlank() },
            ).distinct()
            return parts.takeIf { it.isNotEmpty() }?.joinToString(", ")
        }

        internal fun formatCoordinates(lat: Double, long: Double): String {
            val ns = if (lat >= 0.0) "N" else "S"
            val ew = if (long >= 0.0) "E" else "W"
            return String.format(Locale.US, "%.4f° %s, %.4f° %s", kotlin.math.abs(lat), ns, kotlin.math.abs(long), ew)
        }

        /**
         * Greedy clustering: each photo is absorbed into the first existing
         * cluster within [threshold], otherwise it starts a new cluster.
         */
        fun clusterPhotos(
            items: List<Triple<DpOffset, GeoPoint, Photo>>,
            threshold: Dp,
        ): List<MapCluster> {
            val result = ArrayList<MapCluster>()
            // Each cluster's seed photo's screen offset, parallel to [result]. Grouping is
            // still measured in screen space — the threshold is a chip radius — while
            // MapCluster.position is now geographic, so the two can no longer be one field.
            val anchors = ArrayList<DpOffset>()
            val thresholdVal = threshold.value
            for ((screen, position, photo) in items) {
                val existingIndex = anchors.indexOfFirst { seed ->
                    calculateDistance(seed, screen) < thresholdVal
                }
                if (existingIndex >= 0) {
                    val existing = result[existingIndex]
                    result[existingIndex] = existing.copy(
                        count = existing.count + 1,
                        allPhotos = existing.allPhotos + photo,
                    )
                } else {
                    result.add(MapCluster(position, photo, listOf(photo), 1))
                    anchors.add(screen)
                }
            }
            return result.map { it.copy(allPhotos = it.allPhotos.sortedByDescending(Photo::date)) }
        }

        private fun calculateDistance(p1: DpOffset, p2: DpOffset): Float {
            val dx = p1.x.value - p2.x.value
            val dy = p1.y.value - p2.y.value
            return sqrt(dx.pow(2) + dy.pow(2))
        }
    }
}

@Suppress("FunctionName")
fun PhotoMapViewModelFactory(application: Application): ViewModelProvider.Factory =
    viewModelFactory {
        initializer { PhotoMapViewModel(application) }
    }
