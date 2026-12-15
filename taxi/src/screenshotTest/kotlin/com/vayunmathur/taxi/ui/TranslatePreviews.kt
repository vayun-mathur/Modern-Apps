package com.vayunmathur.taxi.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.map.CameraPosition
import com.vayunmathur.library.map.CameraState
import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.taxi.R
import com.vayunmathur.taxi.data.ActiveRide
import com.vayunmathur.taxi.data.ChargeAccount
import com.vayunmathur.taxi.data.DriverInfo
import com.vayunmathur.taxi.data.DriverLocation
import com.vayunmathur.taxi.data.LatLng
import com.vayunmathur.taxi.data.Place
import com.vayunmathur.taxi.data.Provider
import com.vayunmathur.taxi.data.QuoteResult
import com.vayunmathur.taxi.data.RideQuote
import com.vayunmathur.taxi.data.RideStatus
import com.vayunmathur.taxi.data.RideStopInfo
import com.vayunmathur.taxi.data.VehicleInfo
import com.vayunmathur.taxi.network.lyft.LyftAuthResult
import com.vayunmathur.taxi.ui.dialogs.AddCardDialog
import com.vayunmathur.taxi.ui.dialogs.CancelResultDialog
import com.vayunmathur.taxi.ui.dialogs.CancelRideDialog

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Translator-only screenshot previews (`group = "translate"`) covering every
 * non-store UI state in `:taxi` so `metadata_data/photos/taxi/strings.json`
 * records an exact red-box bounding rect for every UI string.
 */
class TranslatePreviews {

    @PreviewTest
    @Preview(name = "90-ride-empty-pickup", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90RideEmptyPickup() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.nav_ride)) { padding ->
                RideNarrowContent(
                    data = translateRideData(
                        pickup = null,
                        destination = null,
                        pickupQuery = "",
                        destinationQuery = "",
                        results = emptyMap(),
                    ),
                    events = translateRideEvents(),
                    modifier = Modifier.fillMaxSize().padding(padding),
                    initialFocus = RouteField.PICKUP,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "91-ride-searching-dest", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91RideSearchingDest() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.nav_ride)) { padding ->
                RideNarrowContent(
                    data = translateRideData(
                        destination = null,
                        destinationQuery = "",
                        searching = true,
                        active = RouteField.DESTINATION,
                        results = emptyMap(),
                    ),
                    events = translateRideEvents(),
                    modifier = Modifier.fillMaxSize().padding(padding),
                    initialFocus = RouteField.DESTINATION,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "92-ride-comparing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92RideComparing() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.nav_ride)) { padding ->
                RideNarrowContent(
                    data = translateRideData(results = emptyMap(), comparing = true),
                    events = translateRideEvents(),
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-ride-no-fares-snackbar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93RideNoFaresSnackbar() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.nav_ride),
                snackbarHost = {
                    Surface(
                        modifier = Modifier.padding(16.dp).fillMaxWidth(),
                        shape = RoundedCornerShape(4.dp),
                        color = MaterialTheme.colorScheme.inverseSurface,
                    ) {
                        Text(
                            text = stringResource(R.string.booking_open_failed),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            color = MaterialTheme.colorScheme.inverseOnSurface,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                },
            ) { padding ->
                RideNarrowContent(
                    data = translateRideData(results = emptyMap()),
                    events = translateRideEvents(),
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-ride-quotes-surge", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94RideQuotesSurge() {
        val lyftSurge = RideQuote(
            provider = Provider.LYFT,
            productId = "lyft_std",
            displayName = "Lyft Standard",
            fareLowMinor = 1899,
            fareHighMinor = 2199,
            currency = "USD",
            pickupEtaMinutes = 4,
            tripDurationMinutes = 18,
            surgeMultiplier = 1.5,
            capacity = null,
        )
        val lyftXl = RideQuote(
            provider = Provider.LYFT,
            productId = "lyft_xl",
            displayName = "Lyft XL",
            fareLowMinor = 2499,
            fareHighMinor = 2499,
            currency = "USD",
            pickupEtaMinutes = null,
            tripDurationMinutes = 18,
            surgeMultiplier = null,
            capacity = 6,
        )
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.nav_ride)) { padding ->
                RideNarrowContent(
                    data = translateRideData(
                        results = mapOf(
                            Provider.LYFT to QuoteResult.Success(quotes = listOf(lyftSurge, lyftXl)),
                            Provider.UBER to QuoteResult.NotSignedIn,
                        ),
                    ),
                    events = translateRideEvents(),
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "95-accounts-signed-out", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95AccountsSignedOut() {
        DynamicTheme(darkTheme = true) {
            AccountsContent(
                authResolved = true,
                lyftSignedIn = false,
                loadingPayments = false,
                accounts = emptyList(),
                paymentError = null,
                busyId = null,
                onRefresh = {},
                onConnectLyft = {},
                onSignOutRequest = {},
                onAddCardRequest = {},
                onSetDefault = {},
                onRemove = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-accounts-payments", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96AccountsPayments() {
        DynamicTheme(darkTheme = true) {
            AccountsContent(
                authResolved = true,
                lyftSignedIn = true,
                loadingPayments = false,
                accounts = sampleAccounts(),
                paymentError = null,
                busyId = null,
                onRefresh = {},
                onConnectLyft = {},
                onSignOutRequest = {},
                onAddCardRequest = {},
                onSetDefault = {},
                onRemove = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-accounts-no-payments", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97AccountsNoPayments() {
        DynamicTheme(darkTheme = true) {
            AccountsContent(
                authResolved = true,
                lyftSignedIn = true,
                loadingPayments = false,
                accounts = emptyList(),
                paymentError = null,
                busyId = null,
                onRefresh = {},
                onConnectLyft = {},
                onSignOutRequest = {},
                onAddCardRequest = {},
                onSetDefault = {},
                onRemove = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-accounts-payment-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98AccountsPaymentError() {
        DynamicTheme(darkTheme = true) {
            AccountsContent(
                authResolved = true,
                lyftSignedIn = true,
                loadingPayments = false,
                accounts = emptyList(),
                paymentError = "Network unavailable",
                busyId = null,
                onRefresh = {},
                onConnectLyft = {},
                onSignOutRequest = {},
                onAddCardRequest = {},
                onSetDefault = {},
                onRemove = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-lyft-sign-in-phone", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99LyftSignInPhone() {
        DynamicTheme(darkTheme = true) {
            LyftSignInContent(
                phone = "+15551234567",
                onPhoneChange = {},
                code = "",
                onCodeChange = {},
                email = "",
                onEmailChange = {},
                codeSent = false,
                challenge = null,
                busy = false,
                error = stringResource(R.string.lyft_web_challenge, "https://www.lyft.com/login"),
                done = false,
                canSubmit = true,
                onSubmit = {},
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99a-lyft-sign-in-verify", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99aLyftSignInVerify() {
        DynamicTheme(darkTheme = true) {
            LyftSignInContent(
                phone = "+15551234567",
                onPhoneChange = {},
                code = "123456",
                onCodeChange = {},
                email = "rider@example.com",
                onEmailChange = {},
                codeSent = true,
                challenge = LyftAuthResult.NeedsChallenge("email", "you@example.com", null),
                busy = false,
                error = stringResource(R.string.sign_in_save_failed),
                done = false,
                canSubmit = true,
                onSubmit = {},
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99b-lyft-sign-in-done", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99bLyftSignInDone() {
        DynamicTheme(darkTheme = true) {
            LyftSignInContent(
                phone = "+15551234567",
                onPhoneChange = {},
                code = "",
                onCodeChange = {},
                email = "",
                onEmailChange = {},
                codeSent = true,
                challenge = null,
                busy = false,
                error = null,
                done = true,
                canSubmit = false,
                onSubmit = {},
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99c-uber-sign-in", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99cUberSignIn() {
        DynamicTheme(darkTheme = true) {
            UberSignInContent(
                countryCode = "1",
                onCountryCodeChange = {},
                phone = "2135551234",
                onPhoneChange = {},
                code = "",
                onCodeChange = {},
                sessionId = null,
                screenType = "PHONE_SMS_OTP",
                busy = false,
                error = null,
                canSubmit = true,
                onSubmit = {},
                onUseWebView = {},
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99d-uber-connect", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99dUberConnect() {
        DynamicTheme(darkTheme = true) {
            UberConnectContent(
                captured = 3,
                onBack = {},
                onTryNative = {},
                webContent = { Box(it) },
            )
        }
    }

    @PreviewTest
    @Preview(name = "99e-add-card-adding", device = PHONE, group = "translate")
    @Composable
    fun Preview99eAddCardAdding() {
        DynamicTheme(darkTheme = true) {
            AddCardDialog(adding = true, error = null, onDismiss = {}, onSubmit = { _, _ -> })
        }
    }

    @PreviewTest
    @Preview(name = "99f-add-card-invalid-number", device = PHONE, group = "translate")
    @Composable
    fun Preview99fAddCardInvalidNumber() {
        DynamicTheme(darkTheme = true) {
            AddCardDialog(
                adding = false,
                error = stringResource(R.string.card_invalid_number),
                onDismiss = {},
                onSubmit = { _, _ -> },
            )
        }
    }

    @PreviewTest
    @Preview(name = "99g-add-card-invalid-expiry", device = PHONE, group = "translate")
    @Composable
    fun Preview99gAddCardInvalidExpiry() {
        DynamicTheme(darkTheme = true) {
            AddCardDialog(
                adding = false,
                error = stringResource(R.string.card_invalid_expiry),
                onDismiss = {},
                onSubmit = { _, _ -> },
            )
        }
    }

    @PreviewTest
    @Preview(name = "99h-add-card-expired", device = PHONE, group = "translate")
    @Composable
    fun Preview99hAddCardExpired() {
        DynamicTheme(darkTheme = true) {
            AddCardDialog(
                adding = false,
                error = stringResource(R.string.card_expired),
                onDismiss = {},
                onSubmit = { _, _ -> },
            )
        }
    }

    @PreviewTest
    @Preview(name = "99i-add-card-invalid-cvc", device = PHONE, group = "translate")
    @Composable
    fun Preview99iAddCardInvalidCvc() {
        DynamicTheme(darkTheme = true) {
            AddCardDialog(
                adding = false,
                error = stringResource(R.string.card_invalid_cvc),
                onDismiss = {},
                onSubmit = { _, _ -> },
            )
        }
    }

    @PreviewTest
    @Preview(name = "99j-add-card-unsupported", device = PHONE, group = "translate")
    @Composable
    fun Preview99jAddCardUnsupported() {
        DynamicTheme(darkTheme = true) {
            AddCardDialog(
                adding = false,
                error = stringResource(R.string.add_card_unsupported),
                onDismiss = {},
                onSubmit = { _, _ -> },
            )
        }
    }

    @PreviewTest
    @Preview(name = "99k-cancel-ride-cancelling", device = PHONE, group = "translate")
    @Composable
    fun Preview99kCancelRideCancelling() {
        DynamicTheme(darkTheme = true) {
            CancelRideDialog(onConfirm = {}, onDismiss = {}, cancelling = true)
        }
    }

    @PreviewTest
    @Preview(name = "99l-cancel-result-failed", device = PHONE, group = "translate")
    @Composable
    fun Preview99lCancelResultFailed() {
        DynamicTheme(darkTheme = true) {
            CancelResultDialog(outcome = "failed", message = "Network timeout", onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "99m-cancel-result-unsupported", device = PHONE, group = "translate")
    @Composable
    fun Preview99mCancelResultUnsupported() {
        DynamicTheme(darkTheme = true) {
            CancelResultDialog(outcome = "unsupported", message = "", onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "99n-booking-loading-payments", device = PHONE, group = "translate")
    @Composable
    fun Preview99nBookingLoadingPayments() {
        DynamicTheme(darkTheme = true) {
            ProgressDialog(
                message = stringResource(R.string.payment_methods_loading),
                onDismiss = {},
                canDismiss = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "99o-booking-payment-picker", device = PHONE, group = "translate")
    @Composable
    fun Preview99oBookingPaymentPicker() {
        DynamicTheme(darkTheme = true) {
            LyftPaymentPickerDialog(
                accounts = sampleAccounts(),
                selectedId = "acc-1",
                onSelect = {},
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99p-booking-confirm", device = PHONE, group = "translate")
    @Composable
    fun Preview99pBookingConfirm() {
        val quote = RideQuote(
            provider = Provider.LYFT,
            productId = "lyft_std",
            displayName = "Lyft Standard",
            fareLowMinor = 1299,
            fareHighMinor = 1599,
            currency = "USD",
            pickupEtaMinutes = 4,
            tripDurationMinutes = 18,
            surgeMultiplier = null,
            capacity = 4,
        )
        DynamicTheme(darkTheme = true) {
            LyftConfirmBookingDialog(
                quote = quote,
                account = sampleAccounts().first(),
                onConfirm = {},
                onDismiss = {},
                dryRun = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "99q-booking-in-progress", device = PHONE, group = "translate")
    @Composable
    fun Preview99qBookingInProgress() {
        DynamicTheme(darkTheme = true) {
            ProgressDialog(
                message = stringResource(R.string.booking),
                onDismiss = {},
                canDismiss = false,
            )
        }
    }

    @PreviewTest
    @Preview(name = "99r-booking-dry-run", device = PHONE, group = "translate")
    @Composable
    fun Preview99rBookingDryRun() {
        DynamicTheme(darkTheme = true) {
            DryRunDialog(
                requestJson = "{\"ride_type\":\"lyft\"}",
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99s-booking-created", device = PHONE, group = "translate")
    @Composable
    fun Preview99sBookingCreated() {
        DynamicTheme(darkTheme = true) {
            MessageDialog(
                title = stringResource(R.string.ride_created, " (ride-42)"),
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99t-booking-failed", device = PHONE, group = "translate")
    @Composable
    fun Preview99tBookingFailed() {
        DynamicTheme(darkTheme = true) {
            MessageDialog(
                body = stringResource(R.string.booking_failed, "Card declined"),
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99u-booking-no-payment", device = PHONE, group = "translate")
    @Composable
    fun Preview99uBookingNoPayment() {
        DynamicTheme(darkTheme = true) {
            MessageDialog(
                body = stringResource(R.string.booking_no_payment),
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99v-current-ride-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99vCurrentRideEmpty() {
        DynamicTheme(darkTheme = true) {
            CurrentRideContent(loading = false, error = null, onRefresh = {})
        }
    }

    @PreviewTest
    @Preview(name = "99w-current-ride-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99wCurrentRideError() {
        DynamicTheme(darkTheme = true) {
            CurrentRideContent(loading = false, error = "Network unavailable", onRefresh = {})
        }
    }

    @PreviewTest
    @Preview(name = "99x-tracking-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99xTrackingLoading() {
        DynamicTheme(darkTheme = true) {
            RideTrackingContent(
                ride = null,
                driverLoc = null,
                error = null,
                ended = false,
                done = false,
                cancelling = false,
                onCall = {},
                onCancel = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99y-tracking-finding", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99yTrackingFinding() {
        DynamicTheme(darkTheme = true) {
            RideTrackingContent(
                ride = sampleActiveRide(
                    status = RideStatus.PENDING,
                    driver = null,
                    pickupEtaSeconds = null,
                ),
                driverLoc = sampleDriverLocation(),
                error = null,
                ended = false,
                done = false,
                cancelling = false,
                onCall = {},
                onCancel = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99z-tracking-en-route", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99zTrackingEnRoute() {
        DynamicTheme(darkTheme = true) {
            RideTrackingContent(
                ride = sampleActiveRide(
                    status = RideStatus.APPROACHING,
                    driver = sampleDriver(),
                    pickupEtaSeconds = 180,
                ),
                driverLoc = sampleDriverLocation(),
                error = null,
                ended = false,
                done = false,
                cancelling = false,
                onCall = {},
                onCancel = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99za-tracking-arrived", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99zaTrackingArrived() {
        DynamicTheme(darkTheme = true) {
            RideTrackingContent(
                ride = sampleActiveRide(
                    status = RideStatus.ARRIVED,
                    driver = sampleDriver(),
                    pickupEtaSeconds = null,
                ),
                driverLoc = sampleDriverLocation(),
                error = null,
                ended = false,
                done = false,
                cancelling = false,
                onCall = {},
                onCancel = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99zb-tracking-on-trip", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99zbTrackingOnTrip() {
        DynamicTheme(darkTheme = true) {
            RideTrackingContent(
                ride = sampleActiveRide(
                    status = RideStatus.PICKED_UP,
                    driver = sampleDriver(),
                    pickupEtaSeconds = null,
                ),
                driverLoc = sampleDriverLocation(),
                error = null,
                ended = false,
                done = false,
                cancelling = false,
                onCall = {},
                onCancel = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99zc-tracking-complete", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99zcTrackingComplete() {
        DynamicTheme(darkTheme = true) {
            RideTrackingContent(
                ride = sampleActiveRide(
                    status = RideStatus.COMPLETED,
                    driver = sampleDriver(),
                    pickupEtaSeconds = null,
                ),
                driverLoc = sampleDriverLocation(),
                error = null,
                ended = false,
                done = true,
                cancelling = false,
                onCall = {},
                onCancel = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99zd-tracking-ended", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99zdTrackingEnded() {
        DynamicTheme(darkTheme = true) {
            RideTrackingContent(
                ride = sampleActiveRide(
                    status = RideStatus.CANCELED,
                    driver = sampleDriver(),
                    pickupEtaSeconds = null,
                ),
                driverLoc = sampleDriverLocation(),
                error = null,
                ended = true,
                done = true,
                cancelling = false,
                onCall = {},
                onCancel = {},
            )
        }
    }
}

private val SAMPLE_PICKUP = Place(
    name = "Ferry Building",
    address = "1 Ferry Bldg, SF",
    location = LatLng(latitude = 37.7955, longitude = -122.3937),
)

private val SAMPLE_DESTINATION = Place(
    name = "SFO",
    address = "SFO, SF",
    location = LatLng(latitude = 37.6213, longitude = -122.3790),
)

private fun translateRideData(
    pickup: Place? = SAMPLE_PICKUP,
    destination: Place? = SAMPLE_DESTINATION,
    pickupQuery: String = pickup?.name.orEmpty(),
    destinationQuery: String = destination?.name.orEmpty(),
    searching: Boolean = false,
    active: RouteField? = null,
    results: Map<Provider, QuoteResult> = emptyMap(),
    comparing: Boolean = false,
) = RideContentData(
    camera = CameraState(CameraPosition(target = GeoPoint(-122.4194, 37.7749), zoom = 12.0)),
    routeOverlay = null,
    pickup = pickup,
    destination = destination,
    pickupQuery = pickupQuery,
    destinationQuery = destinationQuery,
    suggestions = emptyList(),
    searching = searching,
    active = active,
    results = results,
    comparing = comparing,
)

private fun translateRideEvents() = RideContentEvents(
    onPickupChange = {},
    onPickupFocus = {},
    onResetPickup = {},
    onDestinationChange = {},
    onDestinationFocus = {},
    onClearDestination = {},
    onSearch = {},
    onSelect = {},
    onBook = { _, _ -> },
)

private fun sampleAccounts() = listOf(
    ChargeAccount(
        id = "acc-1",
        chargeToken = null,
        label = "Visa ••4242",
        isDefault = true,
    ),
    ChargeAccount(
        id = "acc-2",
        chargeToken = null,
        label = "Mastercard ••5555",
        isDefault = false,
    ),
)

private fun sampleDriver() = DriverInfo(
    firstName = "Alex",
    lastName = "Chen",
    imageUrl = null,
    phoneNumber = "+15550199",
    rating = 4.9,
)

private fun sampleDriverLocation() = DriverLocation(
    latitude = 37.7880,
    longitude = -122.4010,
    bearing = 45.0,
)

private fun sampleActiveRide(
    status: RideStatus,
    driver: DriverInfo?,
    pickupEtaSeconds: Int?,
) = ActiveRide(
    rideId = "ride-42",
    status = status,
    statusRaw = status.wire,
    driver = driver,
    vehicle = VehicleInfo(
        make = "Toyota",
        model = "Prius",
        color = "Silver",
        licensePlate = "8XYZ123",
        imageUrl = null,
    ),
    driverLocation = sampleDriverLocation(),
    stops = listOf(
        RideStopInfo(
            location = SAMPLE_PICKUP.location,
            name = SAMPLE_PICKUP.name,
            kind = "pickup",
            etaSeconds = pickupEtaSeconds,
            completed = status == RideStatus.PICKED_UP || status.isTerminal,
        ),
        RideStopInfo(
            location = SAMPLE_DESTINATION.location,
            name = SAMPLE_DESTINATION.name,
            kind = "dropoff",
            etaSeconds = 900,
            completed = status.isTerminal,
        ),
    ),
    raw = "",
)
