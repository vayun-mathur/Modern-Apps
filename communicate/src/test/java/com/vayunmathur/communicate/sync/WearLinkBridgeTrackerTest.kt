package com.vayunmathur.communicate.sync

import com.vayunmathur.communicate.data.CommunicateLine
import com.vayunmathur.communicate.intents.DeepLinks
import com.vayunmathur.library.wearlink.communicate.WearCommOp
import com.vayunmathur.library.wearlink.communicate.WearOpKind
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WearLinkBridgeTrackerTest {

    @Test
    fun inFlightTrackerSkipsAlreadySentOpsUntilReconnectOrFailure() {
        val tracker = WearInFlightOpTracker()
        val op1 = WearCommOp(opId = "op-1", kind = WearOpKind.QuickReply, threadKey = "Sim:1", body = "Hi")
        val op2 = WearCommOp(opId = "op-2", kind = WearOpKind.MarkRead, threadKey = "Sim:1")

        // Queueing op1 sends op1.
        assertEquals(listOf(op1), tracker.claimToSend(listOf(op1)))
        // Queueing op2 while op1 is still in-flight sends ONLY op2 (never duplicates op1).
        assertEquals(listOf(op2), tracker.claimToSend(listOf(op1, op2)))
        // Re-flushing with no new ops sends nothing.
        assertEquals(emptyList(), tracker.claimToSend(listOf(op1, op2)))

        // Failed conduit send releases op2 so it can be retried.
        tracker.releaseFailed("op-2")
        assertEquals(listOf(op2), tracker.claimToSend(listOf(op1, op2)))

        // Reconnect force-resends all still-pending ops.
        assertEquals(listOf(op1, op2), tracker.claimToSend(listOf(op1, op2), forceResend = true))

        // Disconnect clears in-flight state so next send retries everything pending.
        tracker.onDisconnected()
        assertEquals(listOf(op1), tracker.claimToSend(listOf(op1)))

        // Result clears that opId from in-flight tracking.
        tracker.onResult("op-1")
        assertEquals(listOf(op1), tracker.claimToSend(listOf(op1)))
    }

    @Test
    fun manifestDeclaresCameraFeaturesNotRequiredForWearInstalls() {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (!File(dir, "settings.gradle.kts").isFile) {
            dir = dir.parentFile ?: error("repo root not found")
        }
        val manifest = File(dir, "communicate/src/main/AndroidManifest.xml").readText()
        assertTrue(
            manifest.contains("android:name=\"android.hardware.camera\"") &&
                manifest.contains("android:name=\"android.hardware.camera.autofocus\"") &&
                manifest.contains("android:name=\"android.hardware.camera.any\""),
            "AndroidManifest must declare camera, camera.autofocus, and camera.any with required=false",
        )
        val features = listOf(
            "android.hardware.camera",
            "android.hardware.camera.autofocus",
            "android.hardware.camera.any",
        )
        for (feature in features) {
            val block = manifest.split("<uses-feature").firstOrNull { it.contains("\"$feature\"") }
                ?: error("missing uses-feature block for $feature")
            assertTrue(
                block.contains("android:required=\"false\""),
                "uses-feature $feature must declare android:required=\"false\"",
            )
        }
    }

    @Test
    fun wearOpenOnPhoneEntityIdParsesIntoConversationDeepLink() {
        val sim = DeepLinks.fromWearThreadKey("Sim:42")
        assertEquals(CommunicateLine.Sim, sim?.line)
        assertEquals(42L, sim?.threadId)
        assertNull(sim?.remoteId)

        val wa = DeepLinks.fromWearThreadKey("WhatsApp:15551234567@s.whatsapp.net")
        assertEquals(CommunicateLine.WhatsApp, wa?.line)
        assertEquals("15551234567@s.whatsapp.net", wa?.remoteId)

        assertNull(DeepLinks.fromWearThreadKey(""))
        assertNull(DeepLinks.fromWearThreadKey("InvalidLine:1"))
    }
}
