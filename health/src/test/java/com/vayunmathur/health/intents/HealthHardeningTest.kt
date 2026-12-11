package com.vayunmathur.health.intents

import android.app.Application
import android.content.Intent
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.health.data.Converters
import com.vayunmathur.health.data.HealthPrefs
import com.vayunmathur.health.platform.AttachmentStore
import com.vayunmathur.health.platform.DoseActionReceiver
import com.vayunmathur.health.platform.DoseScheduler
import com.vayunmathur.health.platform.LabDocumentStore
import com.vayunmathur.health.ui.PermissionsRationaleActivity
import kotlinx.datetime.LocalDate
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class HealthHardeningTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `permissions rationale action contract allows only Health Connect rationale actions`() {
        assertTrue(
            HealthIntentContract.isValidPermissionsRationaleAction(
                HealthIntentContract.ACTION_SHOW_PERMISSIONS_RATIONALE,
            ),
        )
        assertTrue(
            HealthIntentContract.isValidPermissionsRationaleAction(
                HealthIntentContract.ACTION_VIEW_PERMISSION_USAGE,
            ),
        )
        assertFalse(HealthIntentContract.isValidPermissionsRationaleAction(null))
        assertFalse(HealthIntentContract.isValidPermissionsRationaleAction(Intent.ACTION_VIEW))
        assertFalse(HealthIntentContract.isValidPermissionsRationaleAction("com.example.BOGUS"))
    }

    @Test
    fun `permissions rationale activity finishes on unexpected action`() {
        val intent =
            Intent(context, PermissionsRationaleActivity::class.java).apply {
                action = Intent.ACTION_VIEW
            }
        val controller = Robolectric.buildActivity(PermissionsRationaleActivity::class.java, intent).create()
        assertTrue(controller.get().isFinishing)
    }

    @Test
    fun `dose intent and action contracts reject blank, control-char, or unknown actions`() {
        val validDose =
            Intent().apply {
                putExtra(DoseScheduler.EXTRA_SCHEDULE_ID, "sched-1")
                putExtra(DoseScheduler.EXTRA_MEDICATION_ID, "med-1")
            }
        val parsed = HealthIntentContract.parseDoseIntent(validDose)
        assertNotNull(parsed)
        assertEquals("sched-1", parsed.scheduleId)
        assertEquals("med-1", parsed.medicationId)

        val badControl =
            Intent().apply {
                putExtra(DoseScheduler.EXTRA_SCHEDULE_ID, "sched\n1")
                putExtra(DoseScheduler.EXTRA_MEDICATION_ID, "med-1")
            }
        assertNull(HealthIntentContract.parseDoseIntent(badControl))

        val badAction = Intent(validDose).apply { action = "com.example.UNKNOWN" }
        assertNull(HealthIntentContract.parseDoseAction(badAction))

        val validAction = Intent(validDose).apply { action = DoseActionReceiver.ACTION_TAKEN }
        val actionParsed = HealthIntentContract.parseDoseAction(validAction)
        assertNotNull(actionParsed)
        assertEquals(DoseActionReceiver.ACTION_TAKEN, actionParsed.action)
    }

    @Test
    fun `storage filename sanitizer blocks path traversal in AttachmentStore and LabDocumentStore`() {
        assertEquals("att_123.pdf", HealthIntentContract.sanitizeStorageFileName("att_123.pdf"))
        assertNull(HealthIntentContract.sanitizeStorageFileName(""))
        assertNull(HealthIntentContract.sanitizeStorageFileName(".."))
        assertNull(HealthIntentContract.sanitizeStorageFileName("../secret.db"))
        assertNull(HealthIntentContract.sanitizeStorageFileName("sub/file.pdf"))
        assertNull(HealthIntentContract.sanitizeStorageFileName("sub\\file.pdf"))
        assertFailsWith<IllegalArgumentException> {
            AttachmentStore.fileFor(context, "../passwords-db")
        }
        assertFailsWith<IllegalArgumentException> {
            LabDocumentStore.fileFor(context, "../passwords-db")
        }
        assertFalse(LabDocumentStore.exists(context, "../passwords-db"))
    }

    @Test
    fun `HealthPrefs recovers from corrupted SharedPreferences types`() {
        val prefs = HealthPrefs.syncPreferences(context)
        prefs.edit(commit = true) {
            putInt("phr_data_source_id", 42)
            putBoolean("phr_owned_data_source_ids", true)
        }
        assertNull(HealthPrefs.phrDataSourceId(context))
        assertEquals(emptySet(), HealthPrefs.phrOwnedDataSourceIds(context))

        HealthPrefs.cachePhrDataSourceId(context, "ds-1")
        assertEquals("ds-1", HealthPrefs.phrDataSourceId(context))
        assertTrue(HealthPrefs.isOwnPhrDataSource(context, "ds-1"))
    }

    @Test
    fun `Room Converters never throw on out-of-range epoch days`() {
        val converters = Converters()
        assertEquals(LocalDate(1970, 1, 1), converters.toLocalDate(Long.MAX_VALUE))
        assertNull(converters.toLocalDateNullable(Long.MIN_VALUE))
    }
}
