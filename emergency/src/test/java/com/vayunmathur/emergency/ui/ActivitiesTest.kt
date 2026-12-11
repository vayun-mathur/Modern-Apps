package com.vayunmathur.emergency.ui

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.emergency.MainActivity
import com.vayunmathur.emergency.Route
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h1280dp")
class ActivitiesTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `sos activity renders with default and explicit remaining time`() {
        val intent = SosActivity.intent(ctx, 60_000)
        assertEquals(60_000L, intent.getLongExtra("STATE_MILLIS_LEFT", -1))
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        val controller = Robolectric.buildActivity(SosActivity::class.java, intent)
        val activity =
            controller
                .create()
                .start()
                .resume()
                .visible()
                .get()
        ShadowLooper.idleMainLooper()
        assertNotNull(activity)
        // gesture is off by default in the sandbox, so the screen explains
        // instead of counting down and nothing is dialled or started
        assertNullishStarted()
        controller.pause().stop().destroy()

        val defaultController =
            Robolectric.buildActivity(
                SosActivity::class.java,
                SosActivity.intent(ctx),
            )
        val defaultActivity =
            defaultController
                .create()
                .start()
                .resume()
                .visible()
                .get()
        ShadowLooper.idleMainLooper()
        assertNotNull(defaultActivity)
        defaultController.pause().stop().destroy()
    }

    private fun assertNullishStarted() {
        // no foreground SOS service was started by rendering the screen
        val shadow = Shadows.shadowOf(ctx as android.app.Application)
        assertTrue(shadow.nextStartedService == null)
    }

    @Test
    fun `sos deadline intent ages in real time and plain intent does not`() {
        val now = 1_000_000L
        val deadline = SosActivity.intentForDeadline(ctx, now + 4_000)
        assertEquals(4_000L, SosActivity.remainingForIntent(deadline, now))
        assertEquals(1_500L, SosActivity.remainingForIntent(deadline, now + 2_500))
        // a deadline already passed fires at once, never a fresh countdown
        assertEquals(0L, SosActivity.remainingForIntent(deadline, now + 9_000))
        val plain = SosActivity.intent(ctx, 12_000)
        assertEquals(12_000L, SosActivity.remainingForIntent(plain, now + 9_000))
        assertEquals(-1L, SosActivity.remainingForIntent(SosActivity.intent(ctx), now))
    }

    @Test
    fun `host activity is direct-boot aware for pre-unlock responders`() {
        // The lock-screen card must open after a reboot before the owner has
        // unlocked: the repository reads device-protected storage for exactly
        // this, which only works if the activity may run in direct-boot mode.
        val info =
            ctx.packageManager.getActivityInfo(
                android.content.ComponentName(ctx, MainActivity::class.java),
                0,
            )
        assertTrue(info.directBootAware)
    }

    @Test
    fun `entry intents route to view and edit destinations`() {
        assertEquals(Route.ViewInfo, MainActivity.routeFor(Intent(MainActivity.ACTION_EMERGENCY_ASSISTANCE)))
        assertEquals(Route.EditInfo, MainActivity.routeFor(Intent(MainActivity.ACTION_EDIT_EMERGENCY_INFO)))
        assertEquals(Route.EditInfo, MainActivity.routeFor(Intent(MainActivity.ACTION_EDIT_MEDICAL_INFO)))
        assertEquals(Route.ViewInfo, MainActivity.routeFor(null))
    }

    @Test
    fun `view info entry renders and refreshes on resume`() {
        val controller =
            Robolectric.buildActivity(
                MainActivity::class.java,
                Intent(MainActivity.ACTION_EMERGENCY_ASSISTANCE),
            )
        val activity =
            controller
                .create()
                .start()
                .resume()
                .visible()
                .get()
        ShadowLooper.idleMainLooper()
        assertNotNull(activity)
        controller.pause().resume()
        ShadowLooper.idleMainLooper()
        controller.pause().stop().destroy()
    }

    @Test
    fun `edit info entry renders and refreshes on resume`() {
        val controller =
            Robolectric.buildActivity(
                MainActivity::class.java,
                Intent(MainActivity.ACTION_EDIT_EMERGENCY_INFO),
            )
        val activity =
            controller
                .create()
                .start()
                .resume()
                .visible()
                .get()
        ShadowLooper.idleMainLooper()
        assertNotNull(activity)
        controller.pause().resume()
        ShadowLooper.idleMainLooper()
        controller.pause().stop().destroy()
    }

    @Test
    fun `permissions rationale activity is a bare activity`() {
        val controller = Robolectric.buildActivity(PermissionsRationaleActivity::class.java)
        val activity =
            controller
                .create()
                .start()
                .resume()
                .get()
        assertNotNull(activity)
        controller.pause().stop().destroy()
    }
}
