package com.vayunmathur.globalesim.platform

import android.app.Application
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.globalesim.R
import com.vayunmathur.globalesim.data.GlobalEsimPrefs
import com.vayunmathur.globalesim.domain.ActiveNetworkInfo
import com.vayunmathur.globalesim.domain.QuoteMath
import com.vayunmathur.globalesim.domain.sanitizeCheckoutUrl
import com.vayunmathur.globalesim.network.EsimApi
import com.vayunmathur.globalesim.network.ProfileDto
import com.vayunmathur.globalesim.network.RateDto
import com.vayunmathur.globalesim.network.StatusResponse
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.friendlyError
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import java.io.IOException
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** UI state for the single-eSIM storefront. Redacts sensitive tokens in `toString()`. */
data class EsimUiState(
    val loading: Boolean = false,
    val statusLoaded: Boolean = false,
    val refreshing: Boolean = false,
    val ratesRefreshing: Boolean = false,
    /** This install's account id, shown to the user as the "SIM ID". */
    val simId: String? = null,
    val profile: ProfileDto? = null,
    val rates: List<RateDto> = emptyList(),
    val pendingClientSecret: String? = null,
    /** Pending crypto checkout; cleared once the credit lands or the user cancels. */
    val pendingInvoiceUrl: String? = null,
    /** Paid but not yet in the wallet (eSIM being created, or funding retrying). */
    val pendingCreditCents: Long = 0,
    /** The balance shown is last-known; the server couldn't read it live. */
    val balanceStale: Boolean = false,
    /** On-device detected cellular network for live remaining-data estimation. */
    val activeNetwork: ActiveNetworkInfo = ActiveNetworkInfo(),
    /** One-shot snackbar text, consumed by the tab host. */
    val message: String? = null,
) {
    override fun toString(): String =
        "EsimUiState(loading=$loading, statusLoaded=$statusLoaded, refreshing=$refreshing, " +
            "ratesRefreshing=$ratesRefreshing, simId=${if (simId != null) "[REDACTED]" else null}, " +
            "profile=$profile, ratesCount=${rates.size}, " +
            "pendingClientSecret=${if (pendingClientSecret != null) "[REDACTED]" else null}, " +
            "pendingInvoiceUrl=${if (pendingInvoiceUrl != null) "[REDACTED]" else null}, " +
            "pendingCreditCents=$pendingCreditCents, balanceStale=$balanceStale, " +
            "activeNetworkCountry=${activeNetwork.countryIso}, hasMessage=${message != null})"
}

/** Esim View Model: storefront state, top-ups, credit polling, and SIM ID claim. */
class EsimViewModel
    @JvmOverloads
    constructor(
        app: Application,
        private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        private val networkDetector: (provisionedIccid: String?) -> ActiveNetworkInfo =
            ActiveNetworkDetector(app.applicationContext)::detect,
    ) : AndroidViewModel(app) {
        private val prefs = GlobalEsimPrefs(app.applicationContext)

        var state by mutableStateOf(EsimUiState(ratesRefreshing = true))
            private set

        private val _hasLoaded = MutableStateFlow(false)

        /**
         * True once initial local account state ([GlobalEsimPrefs]) finishes
         * loading (even when a fresh account is minted or read fails), so startup
         * holds on [com.vayunmathur.globalesim.Route.Loading] until local state is
         * ready.
         */
        val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

        private var creditWatch: Job? = null
        private var statusJob: Job? = null
        private var ratesJob: Job? = null
        private var networkJob: Job? = null
        private var creditBaselineCents: Long = 0
        private var watchingCrypto = false

        init {
            viewModelScope.launch {
                try {
                    // Mint the anonymous id only. The server creates the eSIM itself
                    // once the account's first payment lands.
                    val account = runSuspendCatching { prefs.getOrCreateAccountId() }
                    account
                        .onSuccess { state = state.copy(simId = it) }
                        .onFailure {
                            logFailure("initAccount", it)
                            state = state.copy(message = friendly(it))
                        }
                } finally {
                    _hasLoaded.value = true
                }
                refreshActiveNetwork()
                refreshRates()
                launch { loadStatus() }
                prefetchStripeKey()
            }
        }

        /**
         * Fetch + cache the publishable key at startup (silent on failure — the
         * purchase flow fetches it on demand anyway).
         */
        private suspend fun prefetchStripeKey() {
            withContext(ioDispatcher) { prefs.getCachedStripeKey() }
            runSuspendCatching { EsimApi.stripeKey().publishableKey }
                .onSuccess { key ->
                    if (key.isNotBlank()) {
                        withContext(ioDispatcher) { prefs.saveStripeKey(key) }
                    }
                }.onFailure {
                    Log.debug(TAG, "Stripe key prefetch skipped: ${failureSummary(it)}")
                }
        }

        private suspend fun accountId(): String = prefs.getOrCreateAccountId()

        fun dismissMessage() {
            state = state.copy(message = null)
        }

        /** One-shot message from non-composable callers (e.g. payment launcher callbacks). */
        fun notifyMessage(text: String) {
            state = state.copy(message = text)
        }

        /** Re-read the currently registered cellular network from the device. */
        fun refreshActiveNetwork(provisionedIccid: String? = state.profile?.iccid) {
            networkJob?.cancel()
            networkJob =
                viewModelScope.launch {
                    val detected =
                        withContext(ioDispatcher) {
                            try {
                                networkDetector(provisionedIccid)
                            } catch (expected: SecurityException) {
                                Log.debug(TAG, "Network detection denied: ${expected::class.simpleName}")
                                null
                            } catch (expected: IllegalStateException) {
                                Log.debug(TAG, "Network detection unavailable: ${expected::class.simpleName}")
                                null
                            }
                        }
                    if (detected != null && detected != state.activeNetwork) {
                        state = state.copy(activeNetwork = detected)
                    }
                }
        }

        fun refreshStatus() {
            refreshActiveNetwork()
            statusJob?.cancel()
            statusJob =
                viewModelScope.launch {
                    state = state.copy(loading = true)
                    try {
                        loadStatus()
                    } finally {
                        if (statusJob === coroutineContext[Job]) {
                            state = state.copy(loading = false)
                        }
                    }
                }
        }

        /** Pull-to-refresh: reload status + balance without the full-card spinner. */
        fun refresh() {
            refreshActiveNetwork()
            statusJob?.cancel()
            statusJob =
                viewModelScope.launch {
                    state = state.copy(refreshing = true)
                    try {
                        loadStatus()
                    } finally {
                        if (statusJob === coroutineContext[Job]) {
                            state = state.copy(refreshing = false)
                        }
                    }
                }
        }

        private suspend fun loadStatus() {
            runSuspendCatching { EsimApi.status(accountId()) }
                .onSuccess { if (applyStatus(it)) creditWatch?.cancel() }
                .onFailure {
                    logFailure("loadStatus", it)
                    state = state.copy(message = friendly(it))
                }
            state = state.copy(statusLoaded = true)
        }

        /**
         * Apply a status read. The server owns the open crypto checkout and any
         * credit still on its way, so its view wins: this restores Reopen/Cancel
         * (and the watcher) after a restart. Returns true when an in-flight
         * payment watch has nothing left to wait for.
         */
        private fun applyStatus(status: StatusResponse): Boolean {
            val previousIccid = state.profile?.iccid
            val profile = status.profile
            val landed =
                profile != null &&
                    !status.balanceStale &&
                    profile.walletUsdCents > creditBaselineCents
            val serverPending = status.pendingInvoiceUrl?.let(::sanitizeCheckoutUrl)
            state =
                state.copy(
                    profile = profile,
                    pendingInvoiceUrl = serverPending,
                    pendingCreditCents = status.pendingCreditCents,
                    balanceStale = status.balanceStale,
                )
            if (profile?.iccid != previousIccid) {
                refreshActiveNetwork(profile?.iccid)
            }
            val stillOwed = status.pendingCreditCents > 0
            if ((serverPending != null || stillOwed) && creditWatch?.isActive != true) {
                captureCreditBaseline()
                watchForCredit(crypto = serverPending != null)
            }
            return when {
                stillOwed -> false
                landed -> true
                // Checkout closed with nothing credited: failed, expired, or too small to count.
                watchingCrypto && serverPending == null -> true
                else -> false
            }
        }

        /**
         * Poll status until the payment shows up in the wallet. Both rails fund
         * the wallet from a server webhook, and NOWPayments can report `finished`
         * before that webhook lands, so the balance is the only reliable "paid"
         * signal. Lives in viewModelScope so polling continues while the user is
         * in the browser and the balance is current on return.
         */
        private fun watchForCredit(crypto: Boolean) {
            creditWatch?.cancel()
            watchingCrypto = crypto
            creditWatch =
                viewModelScope.launch {
                    try {
                        val started = TimeSource.Monotonic.markNow()
                        while (!pollCreditOnce(started)) {
                            // Keep polling until the credit lands or the watch times out.
                        }
                    } finally {
                        // A replacement watch may already own the flag.
                        if (creditWatch === coroutineContext[Job]) watchingCrypto = false
                    }
                }
        }

        private fun captureCreditBaseline() {
            creditBaselineCents = state.profile?.walletUsdCents ?: 0
        }

        fun refreshRates() {
            ratesJob?.cancel()
            ratesJob =
                viewModelScope.launch {
                    state = state.copy(ratesRefreshing = true)
                    try {
                        runSuspendCatching { EsimApi.rates() }
                            .onSuccess { state = state.copy(rates = it.rates) }
                            .onFailure {
                                logFailure("refreshRates", it)
                                state = state.copy(message = friendly(it))
                            }
                    } finally {
                        if (ratesJob === coroutineContext[Job]) {
                            state = state.copy(ratesRefreshing = false)
                        }
                    }
                }
        }

        /**
         * Start a card purchase: fetch the publishable key (once per process)
         * and a PaymentIntent for [amountCents]. The screen presents the
         * PaymentSheet with the resulting client secret; the server credits
         * the wallet via the Stripe webhook.
         */
        fun startCardPurchase(
            amountCents: Long,
            publishableKey: String?,
            onKey: (String) -> Unit,
        ) {
            if (state.loading) return
            viewModelScope.launch {
                state = state.copy(loading = true, pendingClientSecret = null)
                captureCreditBaseline()
                runSuspendCatching {
                    val key = publishableKey?.takeIf { it.isNotBlank() } ?: EsimApi.stripeKey().publishableKey
                    val secret = EsimApi.stripeIntent(accountId(), amountCents).clientSecret
                    if (key.isBlank() || secret.isBlank()) {
                        throw IOException("Incomplete card checkout response")
                    }
                    key to secret
                }.onSuccess { (key, secret) ->
                    onKey(key)
                    state = state.copy(loading = false, pendingClientSecret = secret)
                }.onFailure {
                    logFailure("startCardPurchase", it)
                    state = state.copy(loading = false, message = paymentError(it))
                }
            }
        }

        /** Mark card checkout complete: surface the confirmation message and watch for the webhook credit. */
        fun completeCardPurchase() {
            notifyMessage(text(R.string.payment_complete))
            finishCardPurchase(true)
        }

        /** Clear the pending sheet secret; on success, watch for the webhook credit. */
        fun finishCardPurchase(paid: Boolean) {
            state = state.copy(pendingClientSecret = null, loading = false)
            if (paid) watchForCredit(crypto = false)
        }

        /** Launcher failure: surface the error, then clear exactly like a cancel. */
        fun finishCardPurchaseWithError(error: String) {
            val message = error.ifBlank { text(R.string.payment_failed) }
            state = state.copy(pendingClientSecret = null, loading = false, message = message)
        }

        /**
         * Start a crypto purchase: create a NOWPayments invoice for [amountCents]
         * face value. The screen opens the hosted checkout URL; the server
         * credits the wallet + 5% bonus via the IPN webhook. The server allows
         * one open checkout per account and hands back that one if it exists.
         */
        fun startCryptoPurchase(
            amountCents: Long,
            onInvoiceReady: (String) -> Unit,
        ) {
            if (state.loading) return
            viewModelScope.launch {
                state = state.copy(loading = true)
                captureCreditBaseline()
                runSuspendCatching {
                    val invoice = EsimApi.nowPayInvoice(accountId(), amountCents)
                    val secureUrl =
                        sanitizeCheckoutUrl(invoice.invoiceUrl)
                            ?: throw IOException("Invalid checkout URL")
                    invoice to secureUrl
                }.onSuccess { (invoice, secureUrl) ->
                    state =
                        state.copy(
                            loading = false,
                            pendingInvoiceUrl = secureUrl,
                            message = if (invoice.existing) text(R.string.crypto_checkout_reopened) else null,
                        )
                    watchForCredit(crypto = true)
                    onInvoiceReady(secureUrl)
                }.onFailure {
                    logFailure("startCryptoPurchase", it)
                    val message =
                        if (it is EsimApi.ApiError && it.statusCode == HTTP_CONFLICT) {
                            text(R.string.crypto_payment_in_progress)
                        } else {
                            paymentError(it)
                        }
                    state = state.copy(loading = false, message = message)
                }
            }
        }

        /** Cancel the open crypto checkout here and on the server, freeing the slot. */
        fun clearPendingInvoice() {
            creditWatch?.cancel()
            state = state.copy(pendingInvoiceUrl = null, loading = false)
            viewModelScope.launch {
                runSuspendCatching { EsimApi.nowPayCancel(accountId()) }
                    .onFailure {
                        logFailure("clearPendingInvoice", it)
                        state = state.copy(message = friendly(it))
                    }
            }
        }

        /** Adopt the SIM ID copied from another phone as this phone's account id. */
        fun claim(simId: String) {
            val id = simId.trim()
            if (id.isEmpty() || state.loading) return
            viewModelScope.launch {
                state = state.copy(loading = true)
                runSuspendCatching {
                    EsimApi.claim(id, accountId())
                    prefs.replaceAccountId(id)
                }.onSuccess {
                    creditWatch?.cancel()
                    state =
                        state.copy(
                            simId = id,
                            loading = false,
                            pendingInvoiceUrl = null,
                            pendingClientSecret = null,
                            message = text(R.string.esim_claimed),
                        )
                    loadStatus()
                }.onFailure {
                    logFailure("claim", it)
                    val message =
                        when ((it as? EsimApi.ApiError)?.statusCode) {
                            HTTP_BAD_REQUEST -> text(R.string.invalid_sim_id)
                            HTTP_NOT_FOUND -> text(R.string.sim_id_not_found)
                            HTTP_CONFLICT -> text(R.string.esim_already_on_phone)
                            else -> friendly(it)
                        }
                    state = state.copy(loading = false, message = message)
                }
            }
        }

        /** One credit-watch poll; returns true when the watch should stop. */
        private suspend fun pollCreditOnce(started: TimeSource.Monotonic.ValueTimeMark): Boolean {
            if (started.elapsedNow() >= CREDIT_WATCH_TIMEOUT) {
                state = state.copy(message = text(R.string.payment_not_detected))
                return true
            }
            delay(if (started.elapsedNow() < FAST_POLL_WINDOW) FAST_POLL else SLOW_POLL)
            val status =
                runSuspendCatching { EsimApi.status(accountId()) }
                    .onFailure { Log.debug(TAG, "Credit poll failed: ${failureSummary(it)}") }
                    .getOrNull() ?: return false
            // Data usage can drain the wallet mid-watch; track the low so a
            // top-up still reads as a rise. Stale reads say nothing.
            status.profile?.takeIf { !status.balanceStale }?.let {
                creditBaselineCents = minOf(creditBaselineCents, it.walletUsdCents)
            }
            return applyStatus(status)
        }

        private fun paymentError(t: Throwable): String =
            when ((t as? EsimApi.ApiError)?.statusCode) {
                HTTP_BAD_REQUEST -> {
                    val minCents = QuoteMath.minPaymentCents(hasProfile = state.profile != null)
                    getApplication<Application>().getString(
                        R.string.payment_amount_bounds,
                        QuoteMath.formatCents(minCents),
                        QuoteMath.formatCents(QuoteMath.PAYMENT_MAX_CENTS),
                    )
                }
                else -> friendly(t)
            }

        private fun logFailure(
            action: String,
            t: Throwable,
        ) {
            // Never log account ids, secrets, or raw error bodies.
            Log.error(TAG, "$action failed: ${failureSummary(t)}")
        }

        private fun friendly(t: Throwable): String = getApplication<Application>().friendlyError(t)

        private fun text(
            @StringRes id: Int,
        ): String = getApplication<Application>().getString(id)

        private companion object {
            const val TAG = "EsimViewModel"
            const val HTTP_BAD_REQUEST = 400
            const val HTTP_NOT_FOUND = 404
            const val HTTP_CONFLICT = 409
            val FAST_POLL = 2.seconds
            val SLOW_POLL = 10.seconds
            val FAST_POLL_WINDOW = 2.minutes

            // Crypto settlement waits on block confirmations.
            val CREDIT_WATCH_TIMEOUT = 45.minutes
        }
    }

private suspend inline fun <T> runSuspendCatching(block: suspend () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: IOException) {
        Result.failure(e)
    } catch (e: SerializationException) {
        Result.failure(e)
    } catch (e: IllegalArgumentException) {
        Result.failure(e)
    } catch (e: IllegalStateException) {
        Result.failure(e)
    }

private fun failureSummary(t: Throwable): String =
    when (t) {
        is EsimApi.ApiError -> "HTTP ${t.statusCode}"
        else -> t::class.simpleName ?: "UnknownError"
    }
