package com.vayunmathur.clock.ui

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.wear.compose.material.MaterialTheme
import com.vayunmathur.clock.R
import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.clock.domain.WatchTimer
import com.vayunmathur.clock.platform.RingKind
import com.vayunmathur.clock.platform.WatchRingNotifier
import com.vayunmathur.library.wearlink.clock.WearClockAlarm
import com.vayunmathur.library.wearlink.clock.WearClockSnapshot
import com.vayunmathur.library.wearlink.clock.WearWorldClock
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WearClockUiRegressionTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @get:Rule
    val rule = createComposeRule()

    @Before
    fun setUp() {
        WearClockStore.resetForTest()
    }

    @After
    fun tearDown() {
        WearClockStore.resetForTest()
    }

    @Test
    fun wearTimersScreenRendersBothStatusAndDeleteAndRestartsFinishedTimer() {
        val store = WearClockStore.get(ctx)
        val finishedTimer =
            WatchTimer(
                id = 60_000L, // Deliberately matches the 1-min preset ms to verify prefixed keys never collide!
                label = "01:00",
                totalMillis = 60_000L,
                remainingMillis = 0L,
                running = false,
                finished = true,
            )
        store.upsertTimer(finishedTimer)

        rule.setContent {
            MaterialTheme {
                WearTimersScreen(store = store)
            }
        }

        // Both the status/action chip AND the Delete button must be rendered (not dropped by TransformingLazyColumn).
        rule.onNodeWithText(ctx.getString(R.string.wear_timer_finished)).assertExists()
        rule.onNodeWithText(ctx.getString(R.string.wear_restart)).assertExists()
        rule.onNodeWithText(ctx.getString(R.string.wear_delete)).assertExists()

        // Tapping the finished timer restarts it from totalMillis (60_000L), never 0 ms!
        rule.onNodeWithText(ctx.getString(R.string.wear_restart)).performClick()
        rule.waitForIdle()

        val restarted =
            store.state.value.timers
                .first { it.id == 60_000L }
        assertTrue(restarted.running)
        assertFalse(restarted.finished)
        assertEquals(60_000L, restarted.remainingMillis)
    }

    @Test
    fun wearHomeScreenShowsWorldClocksAndHandlesDuplicateCityNamesWithoutCrashing() {
        val store = WearClockStore.get(ctx)
        store.setSnapshot(
            WearClockSnapshot(
                generatedAtMillis = 1_000L,
                worldClocks =
                    listOf(
                        WearWorldClock("Portland", "America/Los_Angeles"),
                        WearWorldClock("Portland", "America/New_York"),
                    ),
            ),
        )
        rule.setContent {
            MaterialTheme {
                WearHomeScreen(store = store)
            }
        }
        assertEquals(0, rule.onAllNodesWithText("World clock").fetchSemanticsNodes().size)
        assertEquals(2, rule.onAllNodesWithText("Portland").fetchSemanticsNodes().size)
        // Clock is standalone: no cross-app navigation chips to Alarms, Timers, or Stopwatch.
        assertEquals(0, rule.onAllNodesWithText(ctx.getString(R.string.wear_alarms)).fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText(ctx.getString(R.string.wear_timers)).fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText(ctx.getString(R.string.wear_stopwatch)).fetchSemanticsNodes().size)
    }

    @Test
    fun wearRingActivityUsesAlarmAttributesHandlesNewIntentAndDismissesNotificationOnDestroy() {
        assertEquals(AudioAttributes.USAGE_ALARM, WearRingActivity.alarmAudioAttributes().usage)

        val store = WearClockStore.get(ctx)
        store.setSnapshot(
            WearClockSnapshot(
                generatedAtMillis = 1_000L,
                alarms =
                    listOf(
                        WearClockAlarm(
                            alarmId = 88L,
                            label = "Quiet Alarm",
                            hour = 7,
                            minute = 0,
                            enabled = true,
                            vibrate = false,
                            snoozeMinutes = 5,
                        ),
                    ),
            ),
        )
        // Post a ring notification first so we can verify onDestroy cancels it.
        WatchRingNotifier.show(ctx, RingKind.ALARM, 88L, "Quiet Alarm", vibrate = false)
        val nm = shadowOf(ctx.getSystemService(NotificationManager::class.java))
        assertTrue(nm.getNotification(WatchRingNotifier.RING_NOTIFICATION_ID) != null)

        val intent =
            Intent(ctx, WearRingActivity::class.java).apply {
                putExtra(WatchRingNotifier.EXTRA_KIND, RingKind.ALARM.name)
                putExtra(WatchRingNotifier.EXTRA_ID, 88L)
                putExtra(WatchRingNotifier.EXTRA_LABEL, "Quiet Alarm")
            }
        val scenario = ActivityScenario.launch<WearRingActivity>(intent)
        rule.onNodeWithText("Quiet Alarm").assertIsDisplayed()
        rule.onNodeWithText(ctx.getString(R.string.wear_dismiss)).assertExists()

        // Deliver an overlapping timer alert via onNewIntent.
        scenario.onActivity { activity ->
            val timerIntent =
                Intent(ctx, WearRingActivity::class.java).apply {
                    putExtra(WatchRingNotifier.EXTRA_KIND, RingKind.TIMER.name)
                    putExtra(WatchRingNotifier.EXTRA_ID, 99L)
                    putExtra(WatchRingNotifier.EXTRA_LABEL, "Pasta")
                }
            activity.deliverNewIntentForTest(timerIntent)
            assertEquals(RingKind.TIMER, activity.currentAlert.kind)
            assertEquals(99L, activity.currentAlert.id)
            assertEquals("Pasta", activity.currentAlert.label)
        }
        rule.waitForIdle()
        rule.onNodeWithText("Pasta").assertIsDisplayed()

        // Destroying the activity (e.g. hardware back / swipe dismiss) must clear the notification.
        scenario.close()
        assertEquals(null, nm.getNotification(WatchRingNotifier.RING_NOTIFICATION_ID))
    }
}
