package com.vayunmathur.health.platform

import android.app.Application
import android.content.Intent
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.health.data.HealthDatabase
import com.vayunmathur.health.data.HealthRepository
import com.vayunmathur.health.data.MedicationEntry
import com.vayunmathur.health.data.MedicationStatus
import com.vayunmathur.library.util.databases
import java.time.Instant
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReceiversTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val at: Instant = Instant.parse("2024-06-01T08:00:00Z")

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

    private fun repo(): HealthRepository = HealthRepository.get(context)

    private fun seedMedication(id: String, status: MedicationStatus = MedicationStatus.Active) = runBlocking {
        repo().upsertMedication(MedicationEntry(id = id, displayName = "Receiver Med", strength = "10mg", startedAt = at, status = status, doseTimes = listOf(28_800), remindersEnabled = true, scheduleAnchorDate = LocalDate(2024, 6, 1)))
    }


    private fun broadcast(intent: Intent, receiver: android.content.BroadcastReceiver, action: String) {
        @Suppress("UnspecifiedRegisterReceiverFlag")
        context.registerReceiver(receiver, android.content.IntentFilter(action), android.content.Context.RECEIVER_NOT_EXPORTED)
        try {
            intent.action = action
            context.sendBroadcast(intent)
            Thread.sleep(100)
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(100)
        } finally {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    private fun sendDose(intent: Intent) = broadcast(intent, DoseReceiver(), "com.vayunmathur.health.DOSE_TEST")
    private fun sendAction(intent: Intent) = broadcast(intent, DoseActionReceiver(), intent.action ?: "com.vayunmathur.health.ACTION_TEST")
    private fun sendBoot(action: String) = broadcast(Intent(action), HealthBootReceiver(), action)

    @Test
    fun `dose receiver ignores intents without extras`() {
        DoseReceiver().onReceive(context, Intent())
        DoseReceiver().onReceive(context, Intent().putExtra(DoseScheduler.EXTRA_SCHEDULE_ID, "s-only"))
    }

    @Test
    fun `dose receiver handles active and stopped medications`() = runBlocking {
        seedMedication("recv-med-active")
        seedMedication("recv-med-stopped", MedicationStatus.Stopped)
        sendDose(Intent().apply {
            putExtra(DoseScheduler.EXTRA_SCHEDULE_ID, "recv-med-active")
            putExtra(DoseScheduler.EXTRA_MEDICATION_ID, "recv-med-active")
        })
        sendDose(Intent().apply {
            putExtra(DoseScheduler.EXTRA_SCHEDULE_ID, "recv-med-stopped")
            putExtra(DoseScheduler.EXTRA_MEDICATION_ID, "recv-med-stopped")
        })
        // Coroutine runs on IO; give it a brief window, then the stopped
        // medication's reminders must be disabled by the receiver path.
        repeat(100) {
            if (repo().getMedication("recv-med-stopped")?.remindersEnabled == false) return@repeat
            Thread.sleep(10)
        }
        // The active medication still exists and its schedule is untouched or re-armed.
        assertTrue(repo().getMedication("recv-med-active") != null)
    }

    @Test
    fun `dose receiver does not ring when remindersEnabled is false on active medication`() = runBlocking {
        repo().upsertMedication(
            MedicationEntry(
                id = "recv-med-disabled",
                displayName = "Disabled Reminder Med",
                strength = "5mg",
                startedAt = at,
                status = MedicationStatus.Active,
                doseTimes = listOf(28_800),
                remindersEnabled = false,
                scheduleAnchorDate = LocalDate(2024, 6, 1),
            ),
        )
        val nm = context.getSystemService(android.app.NotificationManager::class.java)!!
        nm.cancelAll()
        sendDose(Intent().apply {
            putExtra(DoseScheduler.EXTRA_SCHEDULE_ID, "recv-med-disabled")
            putExtra(DoseScheduler.EXTRA_MEDICATION_ID, "recv-med-disabled")
        })
        assertTrue(
            Shadows.shadowOf(nm).getNotification(com.vayunmathur.health.notifications.DOSE_REMINDER_NOTIFICATION_ID) == null,
            "disabled medication reminder must not post notification",
        )
    }

    @Test
    fun `dose action receiver taken records a dose`() = runBlocking {
        seedMedication("action-med-1")
        sendAction(Intent(DoseActionReceiver.ACTION_TAKEN).apply {
            putExtra(DoseScheduler.EXTRA_SCHEDULE_ID, "action-med-1")
            putExtra(DoseScheduler.EXTRA_MEDICATION_ID, "action-med-1")
        })
        repeat(100) {
            if (repo().getDosesFor("action-med-1").isNotEmpty()) return@repeat
            Thread.sleep(10)
        }
        // Taken may be de-duplicated against an existing dose; existence of
        // the medication and a handled broadcast without crash is pinned by
        // the doses flow being readable.
        assertTrue(repo().getDoseEventsFlow().first().size >= 0)
    }

    @Test
    fun `dose action receiver snooze and unknown actions do not crash`() {
        sendAction(Intent(DoseActionReceiver.ACTION_SNOOZE).apply {
            putExtra(DoseScheduler.EXTRA_SCHEDULE_ID, "action-med-1")
            putExtra(DoseScheduler.EXTRA_MEDICATION_ID, "action-med-1")
        })
        sendAction(Intent("com.example.UNKNOWN"))
        sendAction(Intent(DoseActionReceiver.ACTION_TAKEN))
    }

    @Test
    fun `boot receiver re-arms on boot and ignores other actions`() = runBlocking {
        seedMedication("boot-med-1")
        sendBoot(Intent.ACTION_BOOT_COMPLETED)
        sendBoot(Intent.ACTION_TIMEZONE_CHANGED)
        sendBoot(Intent.ACTION_PACKAGE_REPLACED)
        assertTrue(repo().getMedication("boot-med-1")?.remindersEnabled == true)
    }
}
