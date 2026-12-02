package com.vayunmathur.clock.platform

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import com.vayunmathur.library.ui.RINGTONE_SILENT
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import com.vayunmathur.testsupport.awaitWithMainIdle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Regression tests for the silent-alarm ring bug: an alarm whose ringtone is
 * [RINGTONE_SILENT] ("Silent" in the picker, stored as `"silent"`) fired on
 * the sounding ring channel with FLAG_INSISTENT, so the channel's default
 * alarm sound looped for up to the ten-minute ring timeout.
 * AlarmSoundService honours silent by playing nothing and leaving the ring
 * notification up, so that notification is the sound - it must live on the
 * silent channel with no insistent flag.
 */
@RunWith(RobolectricTestRunner::class)
class AlarmReceiverSilentTest {

    @Before fun setUp() = FakeAndroidKeyStore.install()

    companion object {
        /** See ReceiversAndNotificationsTest: drain the stored SQLCipher error. */
        @org.junit.AfterClass @JvmStatic fun drainStoredDbErrors() {
            repeat(8) {
                run { var pumped = 0; awaitWithMainIdle("pump background work", maxSteps = 25_000) { ++pumped >= 25_000 } }
                try {
                    kotlinx.coroutines.test.runTest { }
                } catch (e: IllegalStateException) {
                    if (e.javaClass.simpleName != "UncaughtExceptionsBeforeTest") throw e
                }
            }
        }
    }

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val nm: NotificationManager get() = ctx.getSystemService(NotificationManager::class.java)

    private fun fire(alarmId: Long, gradualSeconds: Int, ringtoneUri: String?) {
        createNotificationChannels(ctx)
        val intent = Intent().apply {
            putExtra("ALARM_ID", alarmId)
            putExtra(AlarmScheduler.EXTRA_LABEL, "wake")
            putExtra(AlarmScheduler.EXTRA_GRADUAL_SECONDS, gradualSeconds)
            if (ringtoneUri != null) putExtra(AlarmScheduler.EXTRA_RINGTONE_URI, ringtoneUri)
            putExtra(AlarmScheduler.EXTRA_VIBRATE, false)
        }
        AlarmReceiver().onReceive(ctx, intent)
        // The receiver's async reschedule reaches the host-unopenable
        // SQLCipher repository; pump so its failure settles here.
        run { var pumped = 0; awaitWithMainIdle("pump background work", maxSteps = 5_000) { ++pumped >= 400 } }
    }

    private fun posted(): Notification {
        val notification = shadowOf(nm).getNotification(ALARM_RING_NOTIFICATION_ID)
        assertNotNull(notification, "ring notification should be posted")
        return notification
    }

    @Test
    fun silentAlarmUsesSilentChannelWithoutInsistentFlag() {
        fire(alarmId = 9_101L, gradualSeconds = 0, ringtoneUri = RINGTONE_SILENT)
        val notification = posted()
        assertEquals(
            ALARM_CHANNEL_ID, notification.channelId,
            "a silent alarm must not be posted on the sounding ring channel",
        )
        assertTrue(
            notification.flags and Notification.FLAG_INSISTENT == 0,
            "a silent alarm must not loop a sound with FLAG_INSISTENT",
        )
    }

    @Test
    fun silentGradualAlarmUsesSilentChannelWithoutInsistentFlag() {
        fire(alarmId = 9_102L, gradualSeconds = 30, ringtoneUri = RINGTONE_SILENT)
        val notification = posted()
        assertEquals(ALARM_CHANNEL_ID, notification.channelId)
        assertTrue(notification.flags and Notification.FLAG_INSISTENT == 0)
    }

    @Test
    fun soundingAlarmStillUsesRingChannelWithInsistentFlag() {
        fire(alarmId = 9_103L, gradualSeconds = 0, ringtoneUri = null)
        val notification = posted()
        assertEquals(
            ALARM_RING_CHANNEL_ID, notification.channelId,
            "the sounding backstop for a normal alarm must be preserved",
        )
        assertTrue(
            notification.flags and Notification.FLAG_INSISTENT != 0,
            "a normal alarm keeps its insistent backstop ring",
        )
    }
}
