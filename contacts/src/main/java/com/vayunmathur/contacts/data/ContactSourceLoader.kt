package com.vayunmathur.contacts.data

import com.vayunmathur.contacts.data.Contact
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

/** Upper bound one contact source may take before it is abandoned as empty. */
internal const val CONTACT_SOURCE_TIMEOUT_MILLIS = 5_000L

/** Sources for a two-phase contact load: fast list pass, full detail hydration, and SIM. */
internal data class ContactLoadSources(
    val fastDevice: suspend () -> List<Contact>,
    val fullDevice: suspend () -> List<Contact>,
    val sim: suspend () -> List<Contact>,
)

/** Callbacks observed as a two-phase contact load progresses. */
internal data class ContactLoadCallbacks(
    val publish: (List<Contact>) -> Unit = {},
    val onFastReady: () -> Unit = {},
    val onHydrated: () -> Unit = {},
)

/**
 * Loads every contact source independently so one bad source cannot wedge
 * the whole address book (issue 926).
 *
 * The system contacts provider and the ICC ADN provider
 * (`content://icc/adn/subId/<subId>`) are both synchronous Binder calls:
 * a provider that never answers cannot be interrupted by coroutine
 * cancellation. Each source therefore runs on this loader's own
 * supervisor scope, detached from the caller, and the caller only
 * *waits* for it with [withTimeoutOrNull]. Timing out abandons the
 * wait (the stuck Binder thread is left on the IO pool) and surfaces
 * that source as empty; every other source still publishes and the
 * caller's loading state still terminates.
 *
 * Throwing sources are isolated the same way: the failure is logged
 * and reads as an empty source, never as a failed whole load.
 *
 * A timeout only stops the *wait*, it does not discard the source: a
 * provider that is slow rather than wedged (a large address book's
 * whole-book Data query, photos included, can legitimately take
 * longer than [CONTACT_SOURCE_TIMEOUT_MILLIS] on a cold start) still
 * publishes when it eventually lands, via the late-completion path in
 * [loadContacts]. Before that, such a book read as empty on every
 * sync — each start re-ran the same query, timed it out at the same
 * point, and threw the finished result away, so the contacts never
 * showed at all. A late result from a superseded load is dropped so
 * it cannot overwrite a newer load's list.
 */
internal class ContactSourceLoader(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {

    /** Generation of the newest [loadContacts] call; late results from older loads are dropped. */
    private val latestLoadGeneration = AtomicLong(0)

    /** Releases the detached scope; in-flight stuck calls are abandoned. */
    fun close() {
        scope.cancel()
    }

    /**
     * Runs [block] as one isolated source, returning null when it throws
     * or does not answer within [timeoutMillis].
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun <T> load(
        sourceName: String,
        timeoutMillis: Long = CONTACT_SOURCE_TIMEOUT_MILLIS,
        block: suspend () -> T,
    ): T? {
        val deferred = scope.async {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.status(TAG, "Contact source $sourceName failed; treating it as empty", e)
                null
            }
        }
        val result = withTimeoutOrNull(timeoutMillis) { deferred.await() }
        if (result == null && !deferred.isCompleted) {
            Log.status(TAG, "Contact source $sourceName timed out after ${timeoutMillis}ms; treating it as empty")
            deferred.cancel()
        }
        return result
    }

    /**
     * Loads device and SIM contacts in parallel, publishing through
     * [publish] as soon as the device source lands and again with the
     * merged list once the SIM source lands (or times out / fails).
     * Returns the merged list; a failed or hanging source contributes
     * no contacts to the return value, but a source that lands after
     * its timeout still publishes the completed merge (unless a newer
     * load has superseded this one).
     */
    // Broad catches are deliberate: each source crosses an OEM provider
    // that throws undocumented RuntimeExceptions, and a failed source
    // must read as empty rather than fail the merged load.
    @Suppress("TooGenericExceptionCaught")
    private fun asyncContactSource(
        label: String,
        loader: suspend () -> List<Contact>,
    ) = scope.async {
        try {
            loader()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(TAG, "$label contact source failed; treating it as empty", e)
            emptyList()
        }
    }

    private suspend fun awaitSourceWithTimeout(
        label: String,
        deferred: kotlinx.coroutines.Deferred<List<Contact>>,
        timeoutMillis: Long,
    ): Pair<List<Contact>, Boolean> {
        val loaded = withTimeoutOrNull(timeoutMillis) { deferred.await() }
        if (loaded != null) return loaded to false
        Log.status(TAG, "$label contact source timed out after ${timeoutMillis}ms")
        return emptyList<Contact>() to true
    }

    private suspend fun awaitOutcomeWithTimeout(
        label: String,
        deferred: kotlinx.coroutines.Deferred<SourceOutcome>,
        timeoutMillis: Long,
        fallback: List<Contact>,
    ): Pair<List<Contact>, Boolean> {
        val outcome = withTimeoutOrNull(timeoutMillis) { deferred.await() }
        return when (outcome) {
            is SourceOutcome.Loaded -> outcome.contacts to false
            SourceOutcome.Failed -> fallback to false
            null -> {
                Log.status(TAG, "$label contact source timed out after ${timeoutMillis}ms")
                fallback to true
            }
        }
    }

    private fun launchLateOutcomeCompletions(
        generation: Long,
        initialDevice: List<Contact>,
        initialSim: List<Contact>,
        deviceDeferred: kotlinx.coroutines.Deferred<SourceOutcome>?,
        simDeferred: kotlinx.coroutines.Deferred<SourceOutcome>?,
        publish: (List<Contact>) -> Unit,
    ) {
        val lateLock = Any()
        var latestDevice = initialDevice
        var latestSim = initialSim
        fun publishLate() {
            val snapshot = synchronized(lateLock) { latestDevice + latestSim }
            if (latestLoadGeneration.get() == generation) publish(snapshot)
        }
        deviceDeferred?.let { deferred ->
            scope.launch {
                try {
                    val outcome = deferred.await()
                    if (outcome is SourceOutcome.Loaded) {
                        synchronized(lateLock) { latestDevice = outcome.contacts }
                        publishLate()
                    }
                } catch (_: CancellationException) {
                    // Loader closed (ViewModel cleared) before the source landed.
                }
            }
        }
        simDeferred?.let { deferred ->
            scope.launch {
                try {
                    val outcome = deferred.await()
                    if (outcome is SourceOutcome.Loaded) {
                        synchronized(lateLock) { latestSim = outcome.contacts }
                        publishLate()
                    }
                } catch (_: CancellationException) {
                    // Loader closed (ViewModel cleared) before the source landed.
                }
            }
        }
    }

    suspend fun loadContacts(
        deviceLoader: suspend () -> List<Contact>,
        simLoader: suspend () -> List<Contact>,
        timeoutMillis: Long = CONTACT_SOURCE_TIMEOUT_MILLIS,
        publish: (List<Contact>) -> Unit = {},
        previousDevice: List<Contact> = emptyList(),
        previousSim: List<Contact> = emptyList(),
    ): List<Contact> {
        val deviceDeferred = asyncSourceOutcome("Device", deviceLoader)
        val simDeferred = asyncSourceOutcome("SIM", simLoader)
        val generation = latestLoadGeneration.incrementAndGet()
        val (device, deviceTimedOut) =
            awaitOutcomeWithTimeout("Device", deviceDeferred, timeoutMillis, fallback = previousDevice)
        // Preserve already-loaded SIM contacts while simLoader is still in flight so
        // refreshing the main page never removes and then suddenly re-adds SIM contacts.
        if (latestLoadGeneration.get() == generation) publish(device + previousSim)
        val (sim, simTimedOut) =
            awaitOutcomeWithTimeout("SIM", simDeferred, timeoutMillis, fallback = previousSim)
        val merged = device + sim
        if (latestLoadGeneration.get() == generation) publish(merged)
        if (deviceTimedOut || simTimedOut) {
            launchLateOutcomeCompletions(
                generation = generation,
                initialDevice = device,
                initialSim = sim,
                deviceDeferred = deviceDeferred.takeIf { deviceTimedOut },
                simDeferred = simDeferred.takeIf { simTimedOut },
                publish = publish,
            )
        }
        return merged
    }

    private sealed interface SourceOutcome {
        data class Loaded(val contacts: List<Contact>) : SourceOutcome
        data object Failed : SourceOutcome
    }

    @Suppress("TooGenericExceptionCaught")
    private fun asyncSourceOutcome(
        label: String,
        loader: suspend () -> List<Contact>,
    ) = scope.async {
        try {
            SourceOutcome.Loaded(loader())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(TAG, "$label contact source failed; keeping previous contacts", e)
            SourceOutcome.Failed
        }
    }

    /**
     * Two-phase startup load:
     * 1. Runs [ContactLoadSources.fastDevice] and [ContactLoadSources.sim] in parallel, publishes
     *    the fast list, and invokes [ContactLoadCallbacks.onFastReady] so startup UI leaves its
     *    loading screen before heavy detail/photo hydration begins.
     * 2. Runs [ContactLoadSources.fullDevice] without re-querying SIM, merges with the latest
     *    SIM snapshot, publishes the hydrated list, and invokes [ContactLoadCallbacks.onHydrated].
     *
     * A throwing or timed-out full hydration keeps the Phase-1 fast list intact instead of
     * blanking it; late completions from slow sources still publish unless superseded.
     */
    suspend fun loadContactsTwoPhase(
        sources: ContactLoadSources,
        timeoutMillis: Long = CONTACT_SOURCE_TIMEOUT_MILLIS,
        callbacks: ContactLoadCallbacks = ContactLoadCallbacks(),
    ): List<Contact> {
        val fastDeferred = asyncContactSource("Device-fast", sources.fastDevice)
        val simDeferred = asyncContactSource("SIM", sources.sim)
        val generation = latestLoadGeneration.incrementAndGet()
        val state = TwoPhaseState(generation, callbacks)

        val (fastDevice, fastTimedOut) =
            awaitSourceWithTimeout("Device-fast", fastDeferred, timeoutMillis)
        state.updateFastDevice(fastDevice)

        val (sim, simTimedOut) = awaitSourceWithTimeout("SIM", simDeferred, timeoutMillis)
        state.updateSim(sim)

        if (latestLoadGeneration.get() == generation) callbacks.onFastReady()
        if (simTimedOut) launchLateSim(simDeferred, state)
        if (fastTimedOut) launchLateFastDevice(fastDeferred, state)

        val fullDeferred = asyncSourceOutcome("Device-full", sources.fullDevice)
        val fullOutcome = withTimeoutOrNull(timeoutMillis) { fullDeferred.await() }
        when (fullOutcome) {
            is SourceOutcome.Loaded -> state.updateFullDevice(fullOutcome.contacts)
            SourceOutcome.Failed -> Unit
            null -> {
                Log.status(TAG, "Device-full contact source timed out after ${timeoutMillis}ms")
                launchLateFullDevice(fullDeferred, state)
            }
        }
        return state.snapshot()
    }

    private inner class TwoPhaseState(
        private val generation: Long,
        private val callbacks: ContactLoadCallbacks,
    ) {
        private val lock = Any()
        private var latestDevice: List<Contact> = emptyList()
        private var deviceHydrated: Boolean = false
        private var latestSim: List<Contact> = emptyList()

        fun snapshot(): List<Contact> = synchronized(lock) { latestDevice + latestSim }

        fun updateFastDevice(device: List<Contact>) {
            val snap = synchronized(lock) {
                if (deviceHydrated) return
                latestDevice = device
                latestDevice + latestSim
            }
            if (latestLoadGeneration.get() == generation) callbacks.publish(snap)
        }

        fun updateSim(sim: List<Contact>) {
            val snap = synchronized(lock) {
                latestSim = sim
                latestDevice + latestSim
            }
            if (latestLoadGeneration.get() == generation) callbacks.publish(snap)
        }

        fun updateFullDevice(device: List<Contact>) {
            val snap = synchronized(lock) {
                latestDevice = device
                deviceHydrated = true
                latestDevice + latestSim
            }
            if (latestLoadGeneration.get() == generation) {
                callbacks.publish(snap)
                callbacks.onHydrated()
            }
        }
    }

    private fun launchLateSim(
        deferred: kotlinx.coroutines.Deferred<List<Contact>>,
        state: TwoPhaseState,
    ) {
        scope.launch {
            try {
                state.updateSim(deferred.await())
            } catch (_: CancellationException) {
                // Loader closed (ViewModel cleared) before SIM landed.
            }
        }
    }

    private fun launchLateFastDevice(
        deferred: kotlinx.coroutines.Deferred<List<Contact>>,
        state: TwoPhaseState,
    ) {
        scope.launch {
            try {
                state.updateFastDevice(deferred.await())
            } catch (_: CancellationException) {
                // Loader closed (ViewModel cleared) before fast device landed.
            }
        }
    }

    private fun launchLateFullDevice(
        deferred: kotlinx.coroutines.Deferred<SourceOutcome>,
        state: TwoPhaseState,
    ) {
        scope.launch {
            try {
                val late = deferred.await()
                if (late is SourceOutcome.Loaded) {
                    state.updateFullDevice(late.contacts)
                }
            } catch (_: CancellationException) {
                // Loader closed (ViewModel cleared) before full hydration landed.
            }
        }
    }

    private companion object {
        const val TAG = "ContactSourceLoader"
    }
}
