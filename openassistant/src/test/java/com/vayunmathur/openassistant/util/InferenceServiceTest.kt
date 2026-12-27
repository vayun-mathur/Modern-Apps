package com.vayunmathur.openassistant.util

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Service
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.openassistant.service.tryPromoteForeground
import org.robolectric.Robolectric
import org.robolectric.Shadows
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * InferenceService lifecycle surface that does not need the native engine:
 * binding, null-intent start, safe foreground promotion, and the shared prompt/title state.
 * (Inference itself is native-bound: Gemma4Handle cannot load on the JVM.)
 */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class InferenceServiceTest {

    @Test fun promptAndSharedState() {
        assertTrue(InferenceService.DEFAULT_SYSTEM_PROMPT.contains("helpful Android assistant"))
        assertTrue(InferenceService.DEFAULT_SYSTEM_PROMPT.contains("add_to_memory"))
        assertEquals("system_prompt", InferenceService.KEY_SYSTEM_PROMPT)
        InferenceService.newTitle = "A title"
        assertEquals("A title", InferenceService.newTitle)
        InferenceService.newTitle = null
        assertNull(InferenceService.newTitle)
        InferenceService.halt = true
        assertTrue(InferenceService.halt)
        InferenceService.halt = false
    }

    @Test fun serviceLifecycleBasics() {
        val controller = Robolectric.buildService(InferenceService::class.java)
        val service = controller.get()
        var promotions = 0
        service.foregroundPromoter = {
            promotions++
            true
        }
        controller.create()
        // onCreate must never call startForeground: Android can recreate the service from background.
        assertEquals(0, promotions, "onCreate must not promote to foreground")
        assertNull(service.onBind(null))
        // Null intent (system restart) stops cleanly without calling startForeground and is not sticky.
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals(Service.START_NOT_STICKY, service.onStartCommand(null, 0, 1))
        assertEquals(0, promotions, "null restart intent must not promote to foreground")
        assertTrue(Shadows.shadowOf(service).isStoppedBySelf, "null restart intent must call stopSelf")
        // An explicit non-null intent promotes safely and returns START_NOT_STICKY.
        val bare = Intent(ctx, InferenceService::class.java)
        assertEquals(Service.START_NOT_STICKY, service.onStartCommand(bare, 0, 2))
        assertEquals(1, promotions, "explicit start intent should attempt foreground promotion")
        controller.destroy()
    }

    @Test fun disallowedForegroundPromotionStopsEmptyIntentWithoutCrashing() {
        val controller = Robolectric.buildService(InferenceService::class.java)
        val service = controller.get()
        service.foregroundPromoter = { false }
        controller.create()
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val bare = Intent(ctx, InferenceService::class.java)
        assertEquals(Service.START_NOT_STICKY, service.onStartCommand(bare, 0, 7))
        assertTrue(Shadows.shadowOf(service).isStoppedBySelf, "empty intent with denied FGS must stopSelf")
        controller.destroy()
    }

    @Test fun tryPromoteForegroundCatchesDisallowedAndSecurityExceptions() {
        assertTrue(tryPromoteForeground { })
        assertFalse(
            tryPromoteForeground {
                throw ForegroundServiceStartNotAllowedException("Service.startForeground() not allowed")
            },
        )
        assertFalse(tryPromoteForeground { throw IllegalStateException("background start denied") })
        assertFalse(tryPromoteForeground { throw SecurityException("missing FGS permission") })
    }
}
