package com.vayunmathur.contacts.util
import com.vayunmathur.contacts.data.ContactLoadCallbacks
import com.vayunmathur.contacts.data.ContactLoadSources
import com.vayunmathur.contacts.data.ContactSourceLoader

import com.vayunmathur.contacts.data.Contact
import com.vayunmathur.contacts.data.ContactDetails
import com.vayunmathur.contacts.data.Name
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Issue 926 regression: one contact source must never wedge the whole
 * load. These drive [ContactSourceLoader] with fake source seams —
 * throwing, hanging (non-cancellable sleep, like a stuck Binder call
 * into the ICC provider) and healthy — and prove the other source
 * still publishes and the merged load always returns.
 */
@RunWith(RobolectricTestRunner::class)
class ContactSourceLoaderTest {

    private fun contact(id: Long, first: String) = Contact(
        id = id,
        accountType = null,
        accountName = null,
        isFavorite = false,
        details = ContactDetails.empty().copy(
            names = listOf(Name(0, "", first, "", "Lee", "")),
        ),
    )

    @Test
    fun throwingSimSourceLeavesDeviceContactsAndCompletes() = runBlocking {
        val loader = ContactSourceLoader()
        try {
            val device = listOf(contact(7, "Aisha"), contact(8, "Bob"))
            val published = mutableListOf<List<Contact>>()
            val merged = withTimeout(10_000) {
                loader.loadContacts(
                    deviceLoader = { device },
                    simLoader = { throw IllegalStateException("icc wedged") },
                    timeoutMillis = 1_000,
                    publish = { published.add(it) },
                )
            }
            assertEquals(device, merged)
            // Device contacts were published on their own before the merge.
            assertEquals(device, published.first())
        } finally {
            loader.close()
        }
    }

    @Test
    fun hangingSimSourceTimesOutAndDeviceContactsStillPublish() = runBlocking {
        val loader = ContactSourceLoader()
        try {
            val device = listOf(contact(7, "Aisha"))
            val published = mutableListOf<List<Contact>>()
            val started = System.nanoTime()
            val merged = withTimeout(10_000) {
                loader.loadContacts(
                    deviceLoader = { device },
                    // A stuck Binder query cannot be cancelled; sleep
                    // simulates exactly that (delay() would cancel).
                    simLoader = { Thread.sleep(5_000); listOf(contact(9, "Sim")) },
                    timeoutMillis = 150,
                    publish = { published.add(it) },
                )
            }
            val elapsedMillis = (System.nanoTime() - started) / 1_000_000
            assertEquals(device, merged)
            assertEquals(device, published.first())
            assertTrue(elapsedMillis < 4_000, "load took ${elapsedMillis}ms despite the timeout")
        } finally {
            loader.close()
        }
    }

    @Test
    fun hangingDeviceSourceLeavesSimContactsAndCompletes() = runBlocking {
        val loader = ContactSourceLoader()
        try {
            val sim = listOf(contact(-1, "Sim"))
            val merged = withTimeout(10_000) {
                loader.loadContacts(
                    deviceLoader = { Thread.sleep(5_000); listOf(contact(7, "Aisha")) },
                    simLoader = { sim },
                    timeoutMillis = 150,
                )
            }
            assertEquals(sim, merged)
        } finally {
            loader.close()
        }
    }

    @Test
    fun healthySourcesMergeAndSlowSourceWithinTimeoutIsKept() = runBlocking {
        val loader = ContactSourceLoader()
        try {
            val device = listOf(contact(7, "Aisha"))
            val sim = listOf(contact(-1, "Sim"))
            val merged = loader.loadContacts(
                deviceLoader = { device },
                simLoader = { delay(50); sim },
                timeoutMillis = 2_000,
            )
            assertEquals(device + sim, merged)
        } finally {
            loader.close()
        }
    }

    @Test
    fun slowDeviceSourceBeyondTimeoutStillPublishesWhenItLands() = runBlocking {
        val loader = ContactSourceLoader()
        try {
            val device = listOf(contact(7, "Aisha"), contact(8, "Bob"))
            val sim = listOf(contact(-1, "Sim"))
            val published = mutableListOf<List<Contact>>()
            val started = System.nanoTime()
            val merged = withTimeout(10_000) {
                loader.loadContacts(
                    // Slow, not wedged: a non-cancellable sleep longer
                    // than the timeout, like a big book's provider query.
                    deviceLoader = { Thread.sleep(600); device },
                    simLoader = { sim },
                    timeoutMillis = 100,
                    publish = { published.add(it) },
                )
            }
            val elapsedMillis = (System.nanoTime() - started) / 1_000_000
            // The wait still terminates on the timeout with what has landed.
            assertEquals(sim, merged)
            assertTrue(elapsedMillis < 3_000, "load took ${elapsedMillis}ms despite the timeout")
            // And the finished device result is not thrown away: the
            // completed merge publishes when the source lands (#926 —
            // before this, every sync repeated the same timeout and the
            // book read as empty on every start).
            withTimeout(5_000) {
                while (published.lastOrNull() != device + sim) delay(25)
            }
        } finally {
            loader.close()
        }
    }

    @Test
    fun slowSimSourceBeyondTimeoutStillPublishesWhenItLands() = runBlocking {
        val loader = ContactSourceLoader()
        try {
            val device = listOf(contact(7, "Aisha"))
            val sim = listOf(contact(-1, "Sim"))
            val published = mutableListOf<List<Contact>>()
            val merged = withTimeout(10_000) {
                loader.loadContacts(
                    deviceLoader = { device },
                    simLoader = { Thread.sleep(600); sim },
                    timeoutMillis = 100,
                    publish = { published.add(it) },
                )
            }
            assertEquals(device, merged)
            withTimeout(5_000) {
                while (published.lastOrNull() != device + sim) delay(25)
            }
        } finally {
            loader.close()
        }
    }

    @Test
    fun lateResultFromSupersededLoadDoesNotOverwriteNewerList() = runBlocking {
        val loader = ContactSourceLoader()
        try {
            val stale = listOf(contact(1, "Stale"))
            val fresh = listOf(contact(2, "Fresh"))
            val published = mutableListOf<List<Contact>>()
            loader.loadContacts(
                deviceLoader = { Thread.sleep(600); stale },
                simLoader = { emptyList() },
                timeoutMillis = 100,
                publish = { published.add(it) },
            )
            loader.loadContacts(
                deviceLoader = { fresh },
                simLoader = { emptyList() },
                timeoutMillis = 2_000,
                publish = { published.add(it) },
            )
            // Give the first load's late completion time to land.
            delay(900)
            assertEquals(fresh, published.last())
        } finally {
            loader.close()
        }
    }

    @Test
    fun singleSourceLoadIsolatesThrowAndHang() = runBlocking {
        val loader = ContactSourceLoader()
        try {
            assertEquals("ok", loader.load("healthy", 1_000) { "ok" })
            assertNull(loader.load<String>("throwing", 1_000) {
                throw SecurityException("no sim permission")
            })
            assertNull(loader.load<String>("hanging", 150) {
                Thread.sleep(5_000)
                "never"
            })
        } finally {
            loader.close()
        }
    }

    @Test
    fun twoPhasePublishesFastListAndMarksReadyBeforeFullHydrationCompletes() = runBlocking {
        val loader = ContactSourceLoader()
        try {
            val fastDevice = listOf(contact(7, "Aisha").copy(hasFullDetails = false))
            val fullDevice = listOf(contact(7, "Aisha"))
            val sim = listOf(contact(-1, "Sim"))
            val published = java.util.concurrent.CopyOnWriteArrayList<List<Contact>>()
            val fastReady = AtomicBoolean(false)
            val hydrated = AtomicBoolean(false)
            val allowFull = CompletableDeferred<Unit>()

            val job = async {
                loader.loadContactsTwoPhase(
                    sources = ContactLoadSources(
                        fastDevice = { fastDevice },
                        fullDevice = {
                            allowFull.await()
                            fullDevice
                        },
                        sim = { sim },
                    ),
                    timeoutMillis = 2_000,
                    callbacks = ContactLoadCallbacks(
                        publish = { published.add(it) },
                        onFastReady = { fastReady.set(true) },
                        onHydrated = { hydrated.set(true) },
                    ),
                )
            }

            withTimeout(5_000) {
                while (!fastReady.get()) delay(10)
            }
            assertTrue(fastReady.get())
            assertFalse(hydrated.get(), "hydration must not complete before full loader finishes")
            assertEquals(fastDevice + sim, published.last())

            allowFull.complete(Unit)
            val result = withTimeout(5_000) { job.await() }
            assertEquals(fullDevice + sim, result)
            assertTrue(hydrated.get())
            assertEquals(fullDevice + sim, published.last())
        } finally {
            loader.close()
        }
    }

    @Test
    fun twoPhaseTimeoutOnFullHydrationKeepsFastListAndLatePublishesFull() = runBlocking {
        val loader = ContactSourceLoader()
        try {
            val fastDevice = listOf(contact(7, "Aisha").copy(hasFullDetails = false))
            val fullDevice = listOf(contact(7, "Aisha"))
            val sim = listOf(contact(-1, "Sim"))
            val published = java.util.concurrent.CopyOnWriteArrayList<List<Contact>>()
            val fastReady = AtomicBoolean(false)
            val hydrated = AtomicBoolean(false)

            val result = withTimeout(10_000) {
                loader.loadContactsTwoPhase(
                    sources = ContactLoadSources(
                        fastDevice = { fastDevice },
                        fullDevice = {
                            Thread.sleep(600)
                            fullDevice
                        },
                        sim = { sim },
                    ),
                    timeoutMillis = 100,
                    callbacks = ContactLoadCallbacks(
                        publish = { published.add(it) },
                        onFastReady = { fastReady.set(true) },
                        onHydrated = { hydrated.set(true) },
                    ),
                )
            }

            assertTrue(fastReady.get())
            assertFalse(hydrated.get())
            assertEquals(fastDevice + sim, result)
            assertEquals(fastDevice + sim, published.last())

            withTimeout(5_000) {
                while (!hydrated.get()) delay(25)
            }
            assertEquals(fullDevice + sim, published.last())
        } finally {
            loader.close()
        }
    }

    @Test
    fun twoPhaseThrowingFullHydrationKeepsFastListIntact() = runBlocking {
        val loader = ContactSourceLoader()
        try {
            val fastDevice = listOf(contact(7, "Aisha").copy(hasFullDetails = false))
            val published = java.util.concurrent.CopyOnWriteArrayList<List<Contact>>()
            val fastReady = AtomicBoolean(false)
            val hydrated = AtomicBoolean(false)

            val result = withTimeout(5_000) {
                loader.loadContactsTwoPhase(
                    sources = ContactLoadSources(
                        fastDevice = { fastDevice },
                        fullDevice = { throw IllegalStateException("full query failed") },
                        sim = { emptyList() },
                    ),
                    timeoutMillis = 1_000,
                    callbacks = ContactLoadCallbacks(
                        publish = { published.add(it) },
                        onFastReady = { fastReady.set(true) },
                        onHydrated = { hydrated.set(true) },
                    ),
                )
            }

            assertTrue(fastReady.get())
            assertFalse(hydrated.get())
            assertEquals(fastDevice, result)
            assertEquals(fastDevice, published.last())
        } finally {
            loader.close()
        }
    }

    @Test
    fun twoPhaseHangingSimMergesLateWithHydratedDeviceList() = runBlocking {
        val loader = ContactSourceLoader()
        try {
            val fastDevice = listOf(contact(7, "Aisha").copy(hasFullDetails = false))
            val fullDevice = listOf(contact(7, "Aisha"))
            val sim = listOf(contact(-1, "Sim"))
            val published = java.util.concurrent.CopyOnWriteArrayList<List<Contact>>()

            val result = withTimeout(10_000) {
                loader.loadContactsTwoPhase(
                    sources = ContactLoadSources(
                        fastDevice = { fastDevice },
                        fullDevice = { fullDevice },
                        sim = {
                            Thread.sleep(600)
                            sim
                        },
                    ),
                    timeoutMillis = 100,
                    callbacks = ContactLoadCallbacks(
                        publish = { published.add(it) },
                    ),
                )
            }

            assertEquals(fullDevice, result)
            withTimeout(5_000) {
                while (published.lastOrNull() != fullDevice + sim) delay(25)
            }
            assertEquals(fullDevice + sim, published.last())
        } finally {
            loader.close()
        }
    }

    @Test
    fun refreshPreservesPreviousSimContactsWhileSimLoaderIsInFlight() = runBlocking {
        val loader = ContactSourceLoader()
        try {
            val device = listOf(contact(1, "Alice"))
            val prevSim = listOf(contact(-1, "SimOld"))
            val freshSim = listOf(contact(-1, "SimNew"))
            val published = java.util.concurrent.CopyOnWriteArrayList<List<Contact>>()

            val result = withTimeout(5_000) {
                loader.loadContacts(
                    deviceLoader = { device },
                    simLoader = {
                        Thread.sleep(150)
                        freshSim
                    },
                    timeoutMillis = 2_000,
                    publish = { published.add(it) },
                    previousDevice = device,
                    previousSim = prevSim,
                )
            }

            assertEquals(device + freshSim, result)
            assertEquals(2, published.size)
            // First publish (when device landed before SIM) kept previous SIM contacts — zero flicker!
            assertEquals(device + prevSim, published[0])
            assertEquals(device + freshSim, published[1])
        } finally {
            loader.close()
        }
    }

    @Test
    fun refreshPreservesPreviousSimOnFailureAndRemovesOnExplicitEmpty() = runBlocking {
        val loader = ContactSourceLoader()
        try {
            val device = listOf(contact(1, "Alice"))
            val prevSim = listOf(contact(-1, "SimOne"))
            val publishedOnFail = mutableListOf<List<Contact>>()

            val afterFail = withTimeout(5_000) {
                loader.loadContacts(
                    deviceLoader = { device },
                    simLoader = { error("ICC temporarily busy") },
                    timeoutMillis = 1_000,
                    publish = { publishedOnFail.add(it) },
                    previousDevice = device,
                    previousSim = prevSim,
                )
            }
            assertEquals(device + prevSim, afterFail)
            assertTrue(publishedOnFail.all { it.containsAll(prevSim) })

            val afterEmpty = withTimeout(5_000) {
                loader.loadContacts(
                    deviceLoader = { device },
                    simLoader = { emptyList() },
                    timeoutMillis = 1_000,
                    previousDevice = device,
                    previousSim = prevSim,
                )
            }
            assertEquals(device, afterEmpty)
        } finally {
            loader.close()
        }
    }
}
