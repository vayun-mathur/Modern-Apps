package com.vayunmathur.library.wearlink.conduit

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

@RunWith(RobolectricTestRunner::class)
class OpenOnPhoneHostTest {
    @Test
    fun `launchFromHost starts target MainActivity directly when overlay access is granted`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val result =
            OpenOnPhoneLauncher.launchFromHost(
                context = app,
                targetPackage = "com.vayunmathur.camera",
                entityId = "cam-1",
                canLaunchBackground = { true },
            )
        assertEquals(OpenOnPhoneLauncher.HostLaunchResult.LAUNCHED, result)
        val started = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(started)
        assertEquals("com.vayunmathur.camera", started.component?.packageName)
        assertEquals("com.vayunmathur.camera.MainActivity", started.component?.className)
        assertEquals("cam-1", started.getStringExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID))
        assertEquals(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
            started.flags,
        )
    }

    @Test
    fun `launchFromHost delegates to fallback notifier when overlay access is absent`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        var capturedPackage: String? = null
        var capturedEntity: String? = null
        val result =
            OpenOnPhoneLauncher.launchFromHost(
                context = app,
                targetPackage = "com.vayunmathur.notes",
                entityId = "note-42",
                onBackgroundRestricted = { pkg, entity, intent ->
                    capturedPackage = pkg
                    capturedEntity = entity
                    assertEquals("note-42", intent.getStringExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID))
                    true
                },
                canLaunchBackground = { false },
            )
        assertEquals(OpenOnPhoneLauncher.HostLaunchResult.NOTIFIED, result)
        assertEquals("com.vayunmathur.notes", capturedPackage)
        assertEquals("note-42", capturedEntity)
    }

    @Test
    fun `launchFromHost returns RESTRICTED when neither overlay nor fallback is available`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val result =
            OpenOnPhoneLauncher.launchFromHost(
                context = app,
                targetPackage = "com.vayunmathur.todo",
                entityId = "task-9",
                onBackgroundRestricted = null,
                canLaunchBackground = { false },
            )
        assertEquals(OpenOnPhoneLauncher.HostLaunchResult.RESTRICTED, result)
    }
}
