package com.vayunmathur.travel.platform

import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.travel.data.BookedTrip
import com.vayunmathur.travel.data.TRIP_STATUS_CANCELLED
import com.vayunmathur.travel.domain.isCheckoutUnexpired
import com.vayunmathur.travel.network.ChangeRequestInputDto
import com.vayunmathur.travel.network.SearchSliceInputDto
import com.vayunmathur.travel.network.TravelOrderApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val ORDER_OPS_TAG = "Travel.OrderOps"
private const val STATUS_POLL_ROUNDS = 20
private const val STATUS_POLL_INTERVAL_MS = 3_000L

/**
 * Load booking detail for a stored trip: booked trips use the booking
 * reference + last name (`GET /bookings/:ref`), while still-pending trips
 * poll the trip endpoint.
 */
fun TravelViewModel.loadBookingDetail(orderId: String) {
    orderDetailJob?.cancel()
    orderDetailMutable.value = OrderDetailState(loading = true)
    orderDetailJob = viewModelScope.launch {
        val stored = repository.getBookedTrip(orderId)
        if (stored == null) {
            orderDetailMutable.value = OrderDetailState(error = "Trip not found.")
            return@launch
        }
        if (stored.bookingReference.isBlank()) {
            // Not yet booked: refresh the trip and report its status.
            runCatching { com.vayunmathur.travel.network.TravelApi.trip(stored.tripId.ifBlank { stored.orderId }) }
                .onSuccess { trip ->
                    updateStoredTrip(trip)
                    orderDetailMutable.value = OrderDetailState(
                        error = "Payment still pending."
                    )
                }
                .onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    orderDetailMutable.value = OrderDetailState(error = errorMessage(it))
                }
            return@launch
        }
        runCatching { TravelOrderApi.bookingDetail(stored.bookingReference, stored.lastName) }
            .onSuccess { detail ->
                // Keep the local amount/status in sync with servicing reads.
                repository.upsertBookedTrip(
                    stored.copy(
                        amount = detail.totalAmount.ifBlank { stored.amount },
                        currency = detail.currency.ifBlank { stored.currency },
                        status = detail.status,
                    )
                )
                orderDetailMutable.value = OrderDetailState(order = detail)
            }
            .onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                orderDetailMutable.value = OrderDetailState(error = errorMessage(it))
            }
    }
}

/** Refresh the currently shown booking detail. */
fun TravelViewModel.refreshBookingDetail(orderId: String) {
    val current = orderDetailMutable.value
    orderDetailMutable.value = current.copy(loading = true, error = null)
    loadBookingDetail(orderId)
}

/**
 * Re-run checkout for a stored pending trip to get a fresh payment intent
 * (used by "Complete payment" while the checkout has not expired).
 */
fun TravelViewModel.recheckoutForStoredTrip(orderId: String) {
    checkoutJob?.cancel()
    checkoutJob = viewModelScope.launch {
        val stored = repository.getBookedTrip(orderId)
            ?: bookedTrips.value.find { it.orderId == orderId }
            ?: return@launch
        if (!isCheckoutUnexpired(stored.checkoutExpiresAt)) {
            checkoutMutable.value = CheckoutState.Error("Booking session expired.")
            return@launch
        }
        val tripId = stored.tripId.ifBlank { stored.orderId }
        currentTrip = currentTrip?.takeIf { it.tripId == tripId }
        checkoutMutable.value = CheckoutState.Loading
        runCatching { com.vayunmathur.travel.network.TravelApi.checkout(tripId) }
            .onSuccess { checkout ->
                checkoutMutable.value = CheckoutState.Ready(checkout)
                repository.upsertBookedTrip(
                    stored.copy(
                        amount = checkout.totalAmount.takeIf { it.isNotBlank() && it != "0" } ?: stored.amount,
                        currency = checkout.currency.ifBlank { stored.currency },
                        checkoutExpiresAt = checkout.expiresAt,
                    )
                )
            }
            .onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                checkoutMutable.value = CheckoutState.Error(errorMessage(it))
            }
    }
}

fun TravelViewModel.resetCancellation() {
    cancellationMutable.value = CancellationState()
    cancelQuoteJob?.cancel()
    cancelQuoteJob = null
    cancelPollJob?.cancel()
    cancelPollJob = null
}

/**
 * Fetch a cancellation preview for a stored trip (refund, penalty,
 * commitable/message).
 */
fun TravelViewModel.quoteCancellation(orderId: String) {
    cancelQuoteJob?.cancel()
    cancelPollJob?.cancel()
    cancellationMutable.value = CancellationState(loading = true)
    cancelQuoteJob = viewModelScope.launch {
        val stored = repository.getBookedTrip(orderId)
        if (stored == null || stored.bookingReference.isBlank()) {
            cancellationMutable.value = CancellationState(error = "This trip can't be cancelled.")
            return@launch
        }
        runCatching { TravelOrderApi.cancelPreview(stored.bookingReference, stored.lastName) }
            .onSuccess { cancellationMutable.value = CancellationState(quote = it) }
            .onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                cancellationMutable.value = CancellationState(error = errorMessage(it))
            }
    }
}


/** Persists [stored] as cancelled once a cancellation lands. */
private suspend fun TravelViewModel.markTripCancelled(stored: BookedTrip?) {
    stored?.let {
        repository.upsertBookedTrip(it.copy(status = TRIP_STATUS_CANCELLED, awaitingPayment = false))
    }
}
/**
 * Confirm the pending cancellation, then poll until succeeded/failed and
 * update the local trip.
 */
fun TravelViewModel.confirmCancellation(orderId: String) {
    val current = cancellationMutable.value
    if (current.confirming || current.polling || current.done) return
    val quote = current.quote ?: return
    cancellationMutable.value = current.copy(confirming = true, error = null)
    viewModelScope.launch {
        val stored = repository.getBookedTrip(orderId)
        val confirmed = runCatching { TravelOrderApi.confirmCancellation(quote.id) }.getOrElse { t ->
            if (t is kotlinx.coroutines.CancellationException) throw t
            Log.error(ORDER_OPS_TAG, "Failed to confirm cancellation ${quote.id}", t)
            cancellationMutable.value = cancellationMutable.value.copy(
                confirming = false,
                // Surface the server's reason (e.g. window closed, already
                // cancelled); keep a specific fallback for blank messages.
                error = t.message?.takeIf { msg -> msg.isNotBlank() }
                    ?: "Cancellation failed."
            )
            return@launch
        }
        if (confirmed.status == "succeeded") {
            markTripCancelled(stored)
            cancellationMutable.value = cancellationMutable.value.copy(confirming = false, done = true)
            return@launch
        }
        if (confirmed.status == "failed") {
            cancellationMutable.value = cancellationMutable.value.copy(
                confirming = false,
                error = confirmed.message ?: "Cancellation failed."
            )
            return@launch
        }
        // In progress: poll.
        cancellationMutable.value = cancellationMutable.value.copy(confirming = false, polling = true)
        pollCancellationStatus(confirmed.id, stored)
    }
}

private fun TravelViewModel.pollCancellationStatus(operationId: String, stored: BookedTrip?) {
    cancelPollJob?.cancel()
    cancelPollJob = viewModelScope.launch {
        repeat(STATUS_POLL_ROUNDS) { round ->
            if (round > 0) delay(STATUS_POLL_INTERVAL_MS)
            val status = fetchCancellationStatusRound(operationId, stored) ?: return@repeat
            if (status.status == "succeeded") {
                markTripCancelled(stored)
                cancellationMutable.value = cancellationMutable.value.copy(polling = false, done = true)
                return@launch
            }
            if (status.status == "failed") {
                cancellationMutable.value = cancellationMutable.value.copy(
                    polling = false,
                    error = status.message ?: "Cancellation failed.",
                )
                return@launch
            }
        }
        cancellationMutable.value = cancellationMutable.value.copy(
            polling = false,
            error = "Still processing.",
        )
    }
}

private suspend fun fetchCancellationStatusRound(
    operationId: String,
    stored: BookedTrip?,
): com.vayunmathur.travel.network.CancellationDto? {
    val result = runCatching {
        TravelOrderApi.cancellationStatus(
            operationId,
            stored?.bookingReference.orEmpty(),
            stored?.lastName.orEmpty(),
        )
    }
    val failure = result.exceptionOrNull()
    if (failure is kotlinx.coroutines.CancellationException) throw failure
    if (failure != null) {
        Log.debug(ORDER_OPS_TAG, "Transient cancellation status poll failure for $operationId", failure)
    }
    return result.getOrNull()
}

fun TravelViewModel.resetChange() {
    changeMutable.value = ChangeState()
    changePollJob?.cancel()
    changePollJob = null
}

/** Request a change: remove [removeSliceId] and add a slice on [newDate]. */
fun TravelViewModel.requestChange(
    orderId: String,
    removeSliceId: String,
    origin: String,
    destination: String,
    newDate: String,
    cabin: String,
) {
    changeMutable.value = ChangeState(loading = true)
    viewModelScope.launch {
        val stored = repository.getBookedTrip(orderId)
        if (stored == null || stored.bookingReference.isBlank()) {
            changeMutable.value = ChangeState(requested = true, error = "This trip can't be changed.")
            return@launch
        }
        runCatching {
            TravelOrderApi.changeRequest(
                stored.bookingReference,
                stored.lastName,
                ChangeRequestInputDto(
                    removeSliceIds = listOf(removeSliceId),
                    add = listOf(SearchSliceInputDto(origin = origin, destination = destination, date = newDate)),
                    cabin = cabin.ifBlank { null },
                ),
            )
        }
            .onSuccess { changeMutable.value = ChangeState(requested = true, offers = it.offers) }
            .onFailure { t ->
                if (t is kotlinx.coroutines.CancellationException) throw t
                Log.error(ORDER_OPS_TAG, "Change request failed for $orderId", t)
                changeMutable.value = ChangeState(requested = true, error = errorMessage(t))
            }
    }
}

/** Price a change offer (pay / refund / even) before confirming. */
fun TravelViewModel.priceChange(orderId: String, offerId: String) {
    changeMutable.value = changeMutable.value.copy(loading = true, error = null, pricingOfferId = offerId)
    viewModelScope.launch {
        val stored = repository.getBookedTrip(orderId)
        if (stored == null || stored.bookingReference.isBlank()) {
            changeMutable.value = changeMutable.value.copy(loading = false, error = "This trip can't be changed.")
            return@launch
        }
        runCatching { TravelOrderApi.changePrice(offerId, stored.bookingReference, stored.lastName) }
            .onSuccess { changeMutable.value = changeMutable.value.copy(loading = false, price = it) }
            .onFailure { t ->
                if (t is kotlinx.coroutines.CancellationException) throw t
                Log.error(ORDER_OPS_TAG, "Change pricing failed for offer $offerId", t)
                changeMutable.value = changeMutable.value.copy(loading = false, error = errorMessage(t))
            }
    }
}

/**
 * Confirm a change offer: when an extra payment is due the server returns a
 * checkoutUrl (open it in a Custom Tab, then poll); otherwise the change is
 * done and the local trip amount updates.
 */
fun TravelViewModel.confirmChange(orderId: String, offerId: String) {
    val current = changeMutable.value
    if (current.confirming || current.polling || current.done) return
    changeMutable.value = current.copy(confirming = true, error = null)
    viewModelScope.launch {
        val stored = repository.getBookedTrip(orderId)
        if (stored == null || stored.bookingReference.isBlank()) {
            changeMutable.value = changeMutable.value.copy(confirming = false, error = "This trip can't be changed.")
            return@launch
        }
        runCatching { TravelOrderApi.confirmChange(offerId, stored.bookingReference, stored.lastName) }
            .onSuccess { result ->
                if (!result.checkoutUrl.isNullOrBlank()) {
                    changeMutable.value = changeMutable.value.copy(
                        confirming = false,
                        checkoutUrl = result.checkoutUrl,
                        polling = true,
                    )
                    pollChangeStatus(stored)
                } else {
                    val price = changeMutable.value.price
                    if (price != null && price.newFareAmount.isNotBlank()) {
                        repository.upsertBookedTrip(
                            stored.copy(amount = price.newFareAmount, currency = price.currency)
                        )
                    }
                    changeMutable.value = changeMutable.value.copy(confirming = false, done = true)
                }
            }
            .onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                changeMutable.value = changeMutable.value.copy(confirming = false, error = errorMessage(it))
            }
    }
}

private fun TravelViewModel.pollChangeStatus(stored: BookedTrip) {
    changePollJob?.cancel()
    changePollJob = viewModelScope.launch {
        repeat(STATUS_POLL_ROUNDS) { round ->
            if (round > 0) delay(STATUS_POLL_INTERVAL_MS)
            val result = runCatching { TravelOrderApi.changeStatus(stored.bookingReference, stored.lastName) }
            val failure = result.exceptionOrNull()
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            if (failure != null) {
                Log.debug(ORDER_OPS_TAG, "Transient change status poll failure", failure)
            }
            val status = result.getOrNull() ?: return@repeat
            if (status.status == "confirmed") {
                val price = changeMutable.value.price
                if (price != null && price.newFareAmount.isNotBlank()) {
                    repository.upsertBookedTrip(
                        stored.copy(amount = price.newFareAmount, currency = price.currency)
                    )
                }
                changeMutable.value = changeMutable.value.copy(polling = false, done = true)
                return@launch
            }
            if (status.status == "failed") {
                changeMutable.value = changeMutable.value.copy(
                    polling = false,
                    error = "Change failed."
                )
                return@launch
            }
        }
        changeMutable.value = changeMutable.value.copy(
            polling = false,
            error = "Still processing."
        )
    }
}
