package com.vayunmathur.clock.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.clock.Navigation
import com.vayunmathur.clock.Route
import com.vayunmathur.clock.data.Alarm
import com.vayunmathur.clock.data.ClockRepository
import com.vayunmathur.clock.data.Timer
import com.vayunmathur.clock.platform.ClockViewModel
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import com.vayunmathur.testsupport.awaitSemantics
import com.vayunmathur.testsupport.awaitValueBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Verifies per-tab startup gating (`Route.Loading`), lazy `cities.bin` loading,
 * and empty-state suppression when switching to an unloaded tab.
 */
@RunWith(AndroidJUnit4::class)
class ClockStartupLoadingTest {
    @Before
    fun setUp() = FakeAndroidKeyStore.install()

    @get:Rule
    val rule = createComposeRule()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val app: Application get() = ctx as Application
    private fun ds(): DataStoreUtils = DataStoreUtils.getInstance(ctx)

    private class ControllableSources {
        val alarms = MutableSharedFlow<List<Alarm>>(replay = 1)
        val timers = MutableSharedFlow<List<Timer>>(replay = 1)
        val worldClockCities = MutableSharedFlow<List<String>>(replay = 1)
        val citiesDeferred = CompletableDeferred<Map<String, String>>()
        val citiesLoadCalls = AtomicInteger(0)
        val alarmsSubscriptions = AtomicInteger(0)
        val timersSubscriptions = AtomicInteger(0)
        val worldClockSubscriptions = AtomicInteger(0)
    }

    private fun createViewModel(sources: ControllableSources): ClockViewModel =
        ClockViewModel(
            application = app,
            repository = ClockRepository.get(ctx),
            alarmsSource = {
                sources.alarmsSubscriptions.incrementAndGet()
                sources.alarms
            },
            timersSource = {
                sources.timersSubscriptions.incrementAndGet()
                sources.timers
            },
            worldClockCitiesSource = {
                sources.worldClockSubscriptions.incrementAndGet()
                sources.worldClockCities
            },
            citiesLoader = {
                sources.citiesLoadCalls.incrementAndGet()
                sources.citiesDeferred.await()
            },
        )

    private fun sampleAlarm(name: String) =
        Alarm(
            id = 1L,
            time = LocalTime(7, 30),
            name = name,
            enabled = true,
            days = 0,
        )

    private fun sampleTimer(name: String) =
        Timer(
            isRunning = false,
            name = name,
            remainingStartTime = FIXED_INSTANT,
            remainingLength = 5.minutes,
            totalLength = 5.minutes,
            id = 1L,
        )

    @Test
    fun alarmTabResolvesLoadingWithoutWaitingForCitiesTimersOrWorldClock() {
        val sources = ControllableSources()
        val vm = createViewModel(sources)

        rule.setContent { Navigation(ds(), vm, initialRoute = null) }
        rule.waitForIdle()

        // Still on Route.Loading: no empty-state prompt, unrelated sources untouched.
        assertFalse(vm.hasLoadedAlarms.value)
        assertFalse(vm.isReadyForTab(Route.Alarm))
        assertEquals(0, sources.citiesLoadCalls.get())
        assertEquals(0, sources.timersSubscriptions.get())
        assertEquals(0, sources.worldClockSubscriptions.get())
        rule.onNodeWithText("Set an alarm").assertDoesNotExist()

        sources.alarms.tryEmit(listOf(sampleAlarm("Morning standup")))

        rule.awaitSemantics("alarm row rendered after alarms emit") {
            rule.onNodeWithText("Morning standup").runCatching { assertExists() }.isSuccess
        }
        assertTrue(vm.hasLoadedAlarms.value)
        assertTrue(vm.isReadyForTab(Route.Alarm))
        assertFalse(vm.hasLoadedTimers.value)
        assertFalse(vm.hasLoadedWorldClock.value)
        assertFalse(vm.hasLoaded.value)
        assertEquals(0, sources.citiesLoadCalls.get())
        assertEquals(0, sources.timersSubscriptions.get())
        assertEquals(0, sources.worldClockSubscriptions.get())
    }

    @Test
    fun alarmTabResolvesToEmptyStateWhenAlarmsEmitEmpty() {
        val sources = ControllableSources()
        val vm = createViewModel(sources)

        rule.setContent { Navigation(ds(), vm, initialRoute = Route.Alarm) }
        rule.waitForIdle()
        rule.onNodeWithText("Set an alarm").assertDoesNotExist()

        sources.alarms.tryEmit(emptyList())

        rule.awaitSemantics("empty alarm CTA appears once alarms emit empty") {
            rule.onNodeWithText("Set an alarm").runCatching { assertExists() }.isSuccess
        }
        assertTrue(vm.hasLoadedAlarms.value)
        assertEquals(0, sources.citiesLoadCalls.get())
    }

    @Test
    fun timerTabResolvesLoadingWithoutFlashingKeypadOrLoadingCities() {
        val sources = ControllableSources()
        val vm = createViewModel(sources)

        rule.setContent { Navigation(ds(), vm, initialRoute = Route.Timer) }
        rule.waitForIdle()

        assertFalse(vm.hasLoadedTimers.value)
        assertEquals(0, sources.citiesLoadCalls.get())
        assertEquals(0, sources.alarmsSubscriptions.get())
        assertEquals(0, sources.worldClockSubscriptions.get())
        rule.onNodeWithText("00").assertDoesNotExist()

        sources.timers.tryEmit(listOf(sampleTimer("Pasta")))

        rule.awaitSemantics("timer card rendered after timers emit") {
            rule.onNodeWithText("Pasta").runCatching { assertExists() }.isSuccess
        }
        assertTrue(vm.hasLoadedTimers.value)
        assertTrue(vm.isReadyForTab(Route.Timer))
        assertFalse(vm.hasLoadedAlarms.value)
        assertFalse(vm.hasLoadedWorldClock.value)
        assertFalse(vm.hasLoaded.value)
        assertEquals(0, sources.citiesLoadCalls.get())
        assertEquals(0, sources.alarmsSubscriptions.get())
        assertEquals(0, sources.worldClockSubscriptions.get())
    }

    @Test
    fun worldClockTabWaitsForBothWorldClockCitiesAndCitiesBin() {
        val sources = ControllableSources()
        val vm = createViewModel(sources)

        rule.setContent { Navigation(ds(), vm, initialRoute = Route.WorldClock) }
        rule.waitForIdle()

        assertFalse(vm.hasLoadedWorldClock.value)
        assertEquals(0, sources.alarmsSubscriptions.get())
        assertEquals(0, sources.timersSubscriptions.get())
        rule.onNodeWithText("Add city").assertDoesNotExist()

        // Selected city list arrives before cities.bin finishes parsing: must stay on Route.Loading.
        sources.worldClockCities.tryEmit(listOf("Tokyo"))
        rule.waitForIdle()
        assertFalse(vm.hasLoadedWorldClock.value)
        rule.onNodeWithText("Add city").assertDoesNotExist()
        rule.onNodeWithText("Tokyo").assertDoesNotExist()

        // Once cities.bin resolves, WorldClock resolves directly to Tokyo without an empty flash.
        sources.citiesDeferred.complete(mapOf("Tokyo" to "Asia/Tokyo"))
        rule.awaitSemantics("world clock city rendered once both sources emit") {
            rule.onNodeWithText("Tokyo").runCatching { assertExists() }.isSuccess
        }
        assertTrue(vm.hasLoadedWorldClock.value)
        assertTrue(vm.isReadyForTab(Route.WorldClock))
        assertEquals(1, sources.citiesLoadCalls.get())
        assertFalse(vm.hasLoadedAlarms.value)
        assertFalse(vm.hasLoadedTimers.value)
        assertFalse(vm.hasLoaded.value)
    }

    @Test
    fun worldClockTabWaitsForWorldClockCitiesWhenCitiesBinResolvesFirst() {
        val sources = ControllableSources()
        val vm = createViewModel(sources)

        rule.setContent { Navigation(ds(), vm, initialRoute = Route.WorldClock) }
        rule.waitForIdle()

        sources.citiesDeferred.complete(mapOf("London" to "Europe/London"))
        awaitValueBlocking(vm.cities) { it != null }
        rule.waitForIdle()
        assertFalse(vm.hasLoadedWorldClock.value)
        rule.onNodeWithText("Add city").assertDoesNotExist()

        sources.worldClockCities.tryEmit(listOf("London"))
        rule.awaitSemantics("London rendered after selected cities emit") {
            rule.onNodeWithText("London").runCatching { assertExists() }.isSuccess
        }
        assertTrue(vm.hasLoadedWorldClock.value)
    }

    @Test
    fun switchingFromAlarmToWorldClockAndTimerSuppressesEmptyFlashUntilLoaded() {
        val sources = ControllableSources()
        val vm = createViewModel(sources)

        rule.setContent { Navigation(ds(), vm, initialRoute = Route.Alarm) }
        sources.alarms.tryEmit(listOf(sampleAlarm("Wake")))
        rule.awaitSemantics("alarm tab ready") {
            rule.onNodeWithText("Wake").runCatching { assertExists() }.isSuccess
        }
        assertEquals(0, sources.citiesLoadCalls.get())

        // Switch to World Clock: triggers lazy cities.bin load and hides empty CTA until ready.
        rule.onNodeWithText("World clock").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Add city").assertDoesNotExist()

        sources.worldClockCities.tryEmit(listOf("London"))
        sources.citiesDeferred.complete(mapOf("London" to "Europe/London"))
        rule.awaitSemantics("world clock tab renders London") {
            rule.onNodeWithText("London").runCatching { assertExists() }.isSuccess
        }
        assertEquals(1, sources.citiesLoadCalls.get())

        // Switch to Timer: hides keypad until timers emit, then shows the timer card.
        rule.onNodeWithText("Timer").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("00").assertDoesNotExist()

        sources.timers.tryEmit(listOf(sampleTimer("Tea")))
        rule.awaitSemantics("timer tab renders Tea") {
            rule.onNodeWithText("Tea").runCatching { assertExists() }.isSuccess
        }
        assertTrue(vm.hasLoaded.value)
    }

    @Test
    fun ensureCitiesLoadedIsIdempotentAndCombinedHasLoadedWaitsForAllSources() {
        val sources = ControllableSources()
        val vm = createViewModel(sources)

        assertTrue(vm.isReadyForTab(Route.Clock))
        assertTrue(vm.isReadyForTab(Route.Stopwatch))
        assertFalse(vm.isReadyForTab(Route.Alarm))
        assertFalse(vm.isReadyForTab(Route.Timer))
        assertFalse(vm.isReadyForTab(Route.WorldClock))
        assertEquals(0, sources.citiesLoadCalls.get())

        vm.ensureCitiesLoaded()
        vm.ensureCitiesLoaded()
        sources.citiesDeferred.complete(mapOf("Paris" to "Europe/Paris"))
        awaitValueBlocking(vm.cities) { it != null }
        assertEquals(1, sources.citiesLoadCalls.get())
        assertFalse(vm.hasLoadedWorldClock.value)
        assertFalse(vm.hasLoaded.value)

        runBlocking {
            sources.alarms.tryEmit(emptyList())
            vm.alarms.first()
            awaitValueBlocking(vm.hasLoadedAlarms) { it }
            assertFalse(vm.hasLoaded.value)

            sources.timers.tryEmit(emptyList())
            vm.timers.first()
            awaitValueBlocking(vm.hasLoadedTimers) { it }
            assertFalse(vm.hasLoaded.value)

            sources.worldClockCities.tryEmit(emptyList())
            vm.worldClockCities.first()
            awaitValueBlocking(vm.hasLoadedWorldClock) { it }
            awaitValueBlocking(vm.hasLoaded) { it }
        }
        assertTrue(vm.hasLoaded.value)
    }

    private companion object {
        val FIXED_INSTANT: Instant = Instant.fromEpochMilliseconds(1_700_000_000_000L)
    }
}
