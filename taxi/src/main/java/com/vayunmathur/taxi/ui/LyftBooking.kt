package com.vayunmathur.taxi.ui

// DIALOG LOCAL EXCEPTION: multi-step Lyft booking wizard (payment fetch, picker, confirm, booking, dry-run/result) whose intermediate state is a non-serializable quote/places/charge-account set plus pending-ride persistence for process-death reconciliation; it has no route/result shape yet

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.taxi.R
import com.vayunmathur.taxi.data.BookingResult
import com.vayunmathur.taxi.data.ChargeAccount
import com.vayunmathur.taxi.data.PaymentMethodsResult
import com.vayunmathur.taxi.data.Place
import com.vayunmathur.taxi.data.RideQuote
import com.vayunmathur.taxi.data.TaxiPrefs
import com.vayunmathur.taxi.data.lyft.LyftTokenStore
import com.vayunmathur.taxi.data.lyft.PendingRideOffer
import com.vayunmathur.taxi.network.lyft.LyftProvider
import com.vayunmathur.taxi.notifications.RideTrackingService
import kotlinx.coroutines.launch

/** Everything the Lyft booking flow needs, gathered when the user taps a Lyft fare. */
data class LyftBookingRequest(
    val quote: RideQuote,
    val pickup: Place,
    val dropoff: Place,
    val purchaseSessionId: String?,
)

private sealed interface Step {
    data object LoadingPayments : Step

    data class PickPayment(val accounts: List<ChargeAccount>, val selectedId: String?) : Step

    data class Confirm(val account: ChargeAccount?) : Step

    data object Booking : Step

    data class DryRun(val requestJson: String) : Step

    data class Created(val rideId: String?, val status: String?, val raw: String) : Step

    data class Failed(val message: String) : Step
}

/**
 * The in-app Lyft booking flow: pick a card, confirm, then either show the dry-run request (the
 * default, no charge) or the created ride's status. Rendered as a stack of dialogs so it overlays
 * whatever screen launched it; [onDismiss] tears the whole flow down.
 */
@Composable
fun LyftBookingFlow(
    request: LyftBookingRequest,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val provider = remember { LyftProvider(context.applicationContext) }
    var step by remember(request) { mutableStateOf<Step>(Step.LoadingPayments) }
    // Contextual notification ask (todo/files pattern): only when a booking is
    // confirmed and ride tracking starts, ask once and persist that we asked.
    val notificationsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {}
    LaunchedEffect(step) {
        if (step is Step.Created && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val prefs = TaxiPrefs(context)
            if (!prefs.hasAskedNotifications()) {
                prefs.markAskedNotifications()
                if (ContextCompat.checkSelfPermission(
                        context, Manifest.permission.POST_NOTIFICATIONS,
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    notificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }
    val noPaymentMessage = stringResource(R.string.booking_no_payment)
    val connectPromptMessage = stringResource(
        R.string.connect_prompt,
        stringResource(R.string.provider_lyft),
    )

    LaunchedEffect(request) {
        step = when (val result = provider.paymentMethods()) {
            is PaymentMethodsResult.Success ->
                if (result.accounts.isEmpty()) {
                    Step.Failed(noPaymentMessage)
                } else {
                    val default = result.accounts.firstOrNull { it.isDefault } ?: result.accounts.first()
                    Step.PickPayment(result.accounts, default.id)
                }
            is PaymentMethodsResult.NotSignedIn ->
                Step.Failed(connectPromptMessage)
            is PaymentMethodsResult.Failed -> Step.Failed(result.message)
            PaymentMethodsResult.Unsupported ->
                Step.Failed(noPaymentMessage)
        }
    }

    fun book(account: ChargeAccount?) {
        if (step is Step.Booking) return
        step = Step.Booking
        scope.launch {
            // Persist the confirmed offer BEFORE the create call: if the process
            // dies while the request is in flight, the next launch reconciles this
            // against activeRide() instead of booking (and charging) a second time.
            val tokenStore = LyftTokenStore(context.applicationContext)
            if (request.quote.offerId != null) {
                tokenStore.savePendingRide(
                    PendingRideOffer.from(
                        quote = request.quote,
                        pickup = request.pickup,
                        dropoff = request.dropoff,
                        chargeAccountId = account?.id,
                        purchaseSessionId = request.purchaseSessionId,
                        savedAtMs = System.currentTimeMillis(),
                    ),
                )
            }
            step = when (
                val result = provider.createRide(
                    quote = request.quote,
                    pickup = request.pickup,
                    dropoff = request.dropoff,
                    account = account,
                    purchaseSessionId = request.purchaseSessionId,
                    dryRun = false, // createRide enforces dry-run while BOOKING_LIVE is false
                )
            ) {
                is BookingResult.DryRun -> {
                    // Nothing was sent, so nothing is in flight.
                    tokenStore.clearPendingRide()
                    Step.DryRun(result.requestJson)
                }
                is BookingResult.Created -> {
                    // The ride now exists server-side and is tracked by id; the
                    // pending offer has served its purpose.
                    tokenStore.clearPendingRide()
                    // Kick off the background Live Update tracker for the new ride.
                    RideTrackingService.start(context, result.rideId)
                    Step.Created(result.rideId, result.status, result.raw)
                }
                // Failed keeps the pending offer: a transport failure may still have
                // created the ride server-side, so launch reconciliation (activeRide)
                // decides — never an automatic re-book.
                is BookingResult.Failed -> Step.Failed(result.message)
                BookingResult.Unsupported ->
                    Step.Failed(noPaymentMessage)
            }
        }
    }

    when (val current = step) {
        Step.LoadingPayments -> ProgressDialog(
            message = stringResource(R.string.payment_methods_loading),
            onDismiss = onDismiss,
            canDismiss = true,
        )

        is Step.PickPayment -> LyftPaymentPickerDialog(
            accounts = current.accounts,
            selectedId = current.selectedId,
            onSelect = { step = current.copy(selectedId = it) },
            onConfirm = {
                val account = current.accounts.firstOrNull { it.id == current.selectedId }
                step = Step.Confirm(account)
            },
            onDismiss = onDismiss,
        )

        is Step.Confirm -> LyftConfirmBookingDialog(
            quote = request.quote,
            account = current.account,
            onConfirm = { book(current.account) },
            onDismiss = onDismiss,
        )

        Step.Booking -> ProgressDialog(
            message = stringResource(R.string.booking),
            onDismiss = {},
            canDismiss = false,
        )

        is Step.DryRun -> DryRunDialog(current.requestJson, onDismiss)

        is Step.Created -> MessageDialog(
            title = stringResource(R.string.ride_created, current.rideId?.let { " ($it)" } ?: ""),
            onDismiss = onDismiss,
        )

        is Step.Failed -> MessageDialog(
            body = stringResource(R.string.booking_failed, current.message),
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun DryRunDialog(requestJson: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.booking_dry_run_title)) },
        text = {
            Column {
                Text(
                    stringResource(R.string.booking_dry_run_done),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.size(8.dp))
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    Text(
                        requestJson,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.close)) } },
    )
}

@Composable
private fun ProgressDialog(
    message: String,
    onDismiss: () -> Unit,
    canDismiss: Boolean,
) {
    AlertDialog(
        onDismissRequest = { if (canDismiss) onDismiss() },
        title = { Text(message) },
        confirmButton = {},
        dismissButton = if (canDismiss) {
            { TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) } }
        } else {
            null
        },
    )
}

@Composable
private fun MessageDialog(
    onDismiss: () -> Unit,
    title: String? = null,
    body: String? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = title?.let { { Text(it) } },
        text = body?.let {
            {
                Column(
                    Modifier
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState())
                        .semantics { liveRegion = LiveRegionMode.Polite },
                ) {
                    Text(it)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.close)) } },
    )
}
