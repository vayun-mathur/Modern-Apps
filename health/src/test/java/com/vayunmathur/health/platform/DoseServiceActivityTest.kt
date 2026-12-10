package com.vayunmathur.health.platform

import android.app.Application
import android.app.Service
import android.content.Intent
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.health.data.HealthDatabase
import com.vayunmathur.health.data.HealthRepository
import com.vayunmathur.health.data.MedicationEntry
import com.vayunmathur.health.data.MedicationStatus
import com.vayunmathur.health.service.DoseSoundService
import com.vayunmathur.library.util.databases
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DoseServiceActivityTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()

    @BeforeTest
    fun setup() {
        synchronized(databases) {
            if (databases[HealthDatabase::class] == null) {
                databases[HealthDatabase::class] = Room
                    .inMemoryDatabaseBuilder(context, HealthDatabase::class.java)
                    .allowMainThreadQueries()
                    .build()
            }
        }
    }

    @Test
    fun `dose sound service starts sticky and binds null`() {
        val intent = Intent(context, DoseSoundService::class.java).apply {
            putExtra(DoseSoundService.EXTRA_MEDICATION_NAME, "Aspirin")
        }
        val controller = Robolectric.buildService(DoseSoundService::class.java, intent).create()
        val service = controller.get()
        assertEquals(Service.START_STICKY, service.onStartCommand(intent, 0, 1))
        // Second start is a no-op but still sticky.
        assertEquals(Service.START_STICKY, service.onStartCommand(intent, 0, 2))
        assertNull(service.onBind(intent))
        controller.destroy()
    }

    @Test
    fun `dose sound service stops instead of ringing on null intent restart`() {
        val controller = Robolectric.buildService(DoseSoundService::class.java).create()
        val service = controller.get()
        assertEquals(Service.START_NOT_STICKY, service.onStartCommand(null, 0, 1))
        kotlin.test.assertTrue(org.robolectric.Shadows.shadowOf(service).isStoppedBySelf)
        controller.destroy()
    }

    @Test
    fun `dose sound service ongoing notification exposes content intent and actions and updates on second dose`() {
        val first = Intent(context, DoseSoundService::class.java).apply {
            putExtra(DoseScheduler.EXTRA_SCHEDULE_ID, "sched-1")
            putExtra(DoseScheduler.EXTRA_MEDICATION_ID, "med-1")
            putExtra(DoseSoundService.EXTRA_MEDICATION_NAME, "Aspirin 100 mg")
        }
        val controller = Robolectric.buildService(DoseSoundService::class.java, first).create()
        val service = controller.get()
        service.onStartCommand(first, 0, 1)

        val nm = context.getSystemService(android.app.NotificationManager::class.java)!!
        val shadowNm = org.robolectric.Shadows.shadowOf(nm)
        val posted1 = shadowNm.getNotification(com.vayunmathur.health.notifications.DOSE_SERVICE_NOTIFICATION_ID)
        kotlin.test.assertNotNull(posted1)
        kotlin.test.assertNotNull(posted1.contentIntent, "ongoing notification must open reminder screen on tap")
        val actions1 = posted1.actions.orEmpty().map { it.title.toString() }
        kotlin.test.assertTrue(actions1.any { "Taken" in it }, "missing Taken action: $actions1")
        kotlin.test.assertTrue(actions1.any { "Snooze" in it }, "missing Snooze action: $actions1")
        assertEquals("Aspirin 100 mg", posted1.extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString())

        // A second medication arriving while ringing must update the ongoing notification.
        val second = Intent(context, DoseSoundService::class.java).apply {
            putExtra(DoseScheduler.EXTRA_SCHEDULE_ID, "sched-2")
            putExtra(DoseScheduler.EXTRA_MEDICATION_ID, "med-2")
            putExtra(DoseSoundService.EXTRA_MEDICATION_NAME, "Metformin 500 mg")
        }
        service.onStartCommand(second, 0, 2)
        val posted2 = shadowNm.getNotification(com.vayunmathur.health.notifications.DOSE_SERVICE_NOTIFICATION_ID)
        kotlin.test.assertNotNull(posted2)
        assertEquals("Metformin 500 mg", posted2.extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString())
        val takenIntent = org.robolectric.Shadows.shadowOf(posted2.actions[0].actionIntent).savedIntent
        assertEquals("med-2", takenIntent.getStringExtra(DoseScheduler.EXTRA_MEDICATION_ID))

        controller.destroy()
    }
}
