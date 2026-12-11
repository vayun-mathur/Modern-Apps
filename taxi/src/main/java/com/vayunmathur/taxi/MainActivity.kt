package com.vayunmathur.taxi

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import com.vayunmathur.library.image.ImageLoader
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.util.IntentLauncher
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.taxi.data.BookingTrip
import com.vayunmathur.library.image.fetchers.HttpImageFetcher
import com.vayunmathur.taxi.intents.RideHandoffContract
import com.vayunmathur.taxi.notifications.RideLiveUpdate

/** Main Activity: a ma activity implementation for main activity. */
class MainActivity : MaActivity() {
    /** Shared constants and helpers for MainActivity. */
    companion object {
        // Hosts the cross-app AssistantIntent client for taxi (mirrors
        // openassistant MainActivity.intentLauncher). WS-B's DirectionsClient and
        // WS-C's RideEstimate/OrderLookup callers launch intents through this.
        lateinit var intentLauncher: IntentLauncher
        private const val MAX_TRACK_RIDE_ID_LENGTH = 128
    }

    // The ride to open on the tracking screen, set from a notification tap. Held as Compose
    // state so onNewIntent can push a new deep link into the running UI.
    private val trackRideId = mutableStateOf<String?>(null)

    // A trip to pre-fill on the ride screen, set from a `taxi://book` deep link (e.g. the maps
    // route sheet "Book ride" button). Held as Compose state so onNewIntent can push a new trip
    // into the running UI.
    private val bookingTrip = mutableStateOf<BookingTrip?>(null)

    override fun onCreateBeforeContent() {
        NetworkClient.init(this, TrustBundle.STANDARD)
        // Driver photos load over HTTP(S) through the shared image pipeline;
        // the fetch function is built here from NetworkClient so no
        // library-to-library edge is needed (#884).
        ImageLoader.setDefault(
            ImageLoader.Builder(this)
                .remote { data, _ -> HttpImageFetcher.fetch(data, NetworkClient::getBytes) }
                .build(),
        )
        intentLauncher = IntentLauncher(this)

        trackRideId.value = intent.trackRideIdOrNull()
        bookingTrip.value = intent.bookingTripOrNull()
        // No notification ask here: it moved to booking confirmation in
        // LyftBookingFlow, where ride-tracking notifications become relevant.
    }

    @Composable
    override fun Content() {
        // XR: spatial panel on headsets, direct render everywhere else.
        SpatialAppHost {
            Navigation(trackRideId, bookingTrip)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.trackRideIdOrNull()?.let { trackRideId.value = it }
        intent.bookingTripOrNull()?.let { bookingTrip.value = it }
    }

    private fun Intent.trackRideIdOrNull(): String? =
        getStringExtra(RideLiveUpdate.EXTRA_TRACK_RIDE_ID)
            ?.trim()
            ?.takeIf { id ->
                id.isNotEmpty() && id.length <= MAX_TRACK_RIDE_ID_LENGTH && id.none(Char::isISOControl)
            }

    // taxi://book?pickup_lat=&pickup_lng=&dest_lat=&dest_lng=(&labels…) — the cross-app
    // "start a booking with this trip pre-filled" deep link (see RideHandoffContract). Returns
    // null for anything else so a bad/other link degrades to a plain launch.
    private fun Intent.bookingTripOrNull(): BookingTrip? =
        RideHandoffContract.parseBooking(data?.toString())
}
