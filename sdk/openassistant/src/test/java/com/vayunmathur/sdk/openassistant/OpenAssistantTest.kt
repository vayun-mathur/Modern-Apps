package com.vayunmathur.sdk.openassistant

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageInfo
import android.os.Bundle
import android.os.Looper
import android.os.ResultReceiver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowLooper
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class OpenAssistantTest {

    private val app: Context get() = ApplicationProvider.getApplicationContext()

    private fun installAssistant() {
        val info = PackageInfo().apply { packageName = "com.vayunmathur.openassistant" }
        Shadows.shadowOf(app.packageManager).installPackage(info)
    }

    private fun nextStartedService(): Intent? =
        Shadows.shadowOf(app as android.app.Application).nextStartedService

    private fun receiverOf(intent: Intent): ResultReceiver {
        @Suppress("DEPRECATION")
        val receiver = intent.getParcelableExtra<ResultReceiver>("RECEIVER")
        return assertNotNull(receiver)
    }

    // Regression for the OpenAssistant process crash on SDK calls: the
    // receiver on the wire must be the plain framework ResultReceiver, not
    // this SDK's SecureResultReceiver subclass, which the OpenAssistant app
    // does not ship and died unmarshalling (ClassNotFoundException in
    // InferenceService.onStartCommand). Robolectric's parcel shadow drops
    // the ResultReceiver binder, so a simulated service can never answer
    // through it; the dispatch tests assert the launch side here and the
    // result mapping is covered directly in decodeInferenceResult tests.
    private fun assertPlainFrameworkReceiver(intent: Intent) {
        val receiver = receiverOf(intent)
        assertEquals(ResultReceiver::class.java, receiver.javaClass)
        assertEquals("android.os.ResultReceiver", receiver.javaClass.name)
    }

    private fun idleMain() {
        ShadowLooper.idleMainLooper()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun notAvailableByDefault() {
        val oa = OpenAssistant(app)
        assertEquals(false, oa.isAvailable())
    }

    @Test fun generateThrowsWhenNotInstalled() = runBlocking {
        val oa = OpenAssistant(app)
        val e = assertFailsWith<AssistantNotInstalledException> { oa.generate("hi") }
        assertEquals("OpenAssistant app is not installed on this device", e.message)
        assertFailsWith<AssistantNotInstalledException> { oa.generateJson("hi", "{}") }
        Unit
    }

    @Test fun availableAfterInstall() {
        installAssistant()
        assertTrue(OpenAssistant(app).isAvailable())
    }

    @Test fun generateSendsIntentWithPlainFrameworkReceiver() = runBlocking {
        installAssistant()
        val oa = OpenAssistant(app, timeoutMs = 10_000)
        val deferred = async(Dispatchers.Default) { oa.generate("hello") }
        // Wait until the service intent has been dispatched.
        var intent: Intent? = null
        var guard = 0
        while (intent == null && guard++ < 100) {
            idleMain()
            intent = nextStartedService()
            if (intent == null) Thread.sleep(10)
        }
        val started = assertNotNull(intent, "no service intent dispatched")
        assertEquals(
            ComponentName("com.vayunmathur.openassistant", "com.vayunmathur.openassistant.util.InferenceService"),
            started.component,
        )
        assertEquals("hello", started.getStringExtra("user_text"))
        // generate() without a schema must send the default response schema.
        assertTrue(started.getStringExtra("schema")!!.contains("\"response\""))
        assertPlainFrameworkReceiver(started)
        assertFalse(deferred.isCompleted)
        deferred.cancel()
    }

    @Test fun generateJsonSendsCustomSchema() = runBlocking {
        installAssistant()
        val oa = OpenAssistant(app, timeoutMs = 10_000)
        val schema = "{\"type\":\"object\",\"properties\":{\"x\":{\"type\":\"number\"}}}"
        val deferred = async(Dispatchers.Default) { oa.generateJson("count", schema) }
        var intent: Intent? = null
        var guard = 0
        while (intent == null && guard++ < 100) {
            idleMain()
            intent = nextStartedService()
            if (intent == null) Thread.sleep(10)
        }
        val started = assertNotNull(intent)
        assertEquals(schema, started.getStringExtra("schema"))
        assertEquals("count", started.getStringExtra("user_text"))
        assertPlainFrameworkReceiver(started)
        assertFalse(deferred.isCompleted)
        deferred.cancel()
    }

    @Test fun successResultDecodesJsonAndNullDataReturnsEmpty() {
        assertEquals("{\"a\":1}", decodeInferenceResult(0, Bundle().apply { putString("json_result", "{\"a\":1}") }))
        assertEquals("", decodeInferenceResult(0, null))
        assertEquals("", decodeInferenceResult(0, Bundle()))
    }

    @Test fun errorResultThrowsAssistantException() {
        val e = assertFailsWith<AssistantException> {
            decodeInferenceResult(1, Bundle().apply { putString("error", "model exploded") })
        }
        assertEquals("model exploded", e.message)
    }

    @Test fun errorResultWithoutMessageUsesFallback() {
        val e = assertFailsWith<AssistantException> { decodeInferenceResult(7, null) }
        assertEquals("Inference failed", e.message)
        val e2 = assertFailsWith<AssistantException> { decodeInferenceResult(-1, Bundle()) }
        assertEquals("Inference failed", e2.message)
    }

    @Test fun generateTimesOutWhenServiceNeverResponds() = runBlocking {
        installAssistant()
        val oa = OpenAssistant(app, timeoutMs = 300)
        // Never silence: a service that never answers ends in an explicit
        // error the caller can show, not a raw coroutine timeout.
        val e = assertFailsWith<AssistantException> { oa.generate("slow") }
        assertTrue(e.message!!.contains("did not respond"), e.message)
        Unit
    }

    @Test fun imageExtractionTimesOutWhenServiceNeverResponds() = runBlocking {
        installAssistant()
        val oa = OpenAssistant(app, timeoutMs = 300)
        val e = assertFailsWith<AssistantException> {
            oa.generateJsonWithImages("extract", "{}", listOf("/tmp/page-1.png"))
        }
        assertTrue(e.message!!.contains("did not respond"), e.message)
        Unit
    }

    @Test fun defaultTimeoutCoversServiceInferenceBudget() {
        // The InferenceService intent budget is 300 s (its chat turns get
        // the same); the SDK default must sit above it so the service's own
        // timeout error is what callers normally see, with this as backstop.
        assertTrue(
            OpenAssistant.DEFAULT_TIMEOUT_MS >= 300_000L,
            "SDK default ${OpenAssistant.DEFAULT_TIMEOUT_MS} must cover the 300s service budget",
        )
    }

    /** Context whose startForegroundService always throws [failure]. */
    private fun throwingContext(failure: RuntimeException): Context = object : ContextWrapper(app) {
        override fun startForegroundService(service: Intent?): ComponentName? = throw failure
    }

    @Test fun securityExceptionBecomesAssistantException() = runBlocking {
        installAssistant()
        val oa = OpenAssistant(throwingContext(SecurityException("denied")), timeoutMs = 10_000)
        val e = assertFailsWith<AssistantException> { oa.generate("hi") }
        assertTrue(e.message!!.contains("Failed to start InferenceService"), e.message)
        assertTrue(e.message!!.contains("denied"), e.message)
        val e2 = assertFailsWith<AssistantException> {
            OpenAssistant(throwingContext(IllegalStateException("bg start")), timeoutMs = 10_000)
                .generateJson("hi", "{}")
        }
        assertTrue(e2.message!!.contains("bg start"), e2.message)
    }

    @Test fun generateJsonWithImagesSendsImagePathsWithPlainFrameworkReceiver() = runBlocking {
        installAssistant()
        val oa = OpenAssistant(app, timeoutMs = 10_000)
        val deferred = async(Dispatchers.Default) {
            oa.generateJsonWithImages("extract", "{}", listOf("/tmp/page-1.png"))
        }
        var intent: Intent? = null
        var guard = 0
        while (intent == null && guard++ < 100) {
            idleMain(); intent = nextStartedService(); if (intent == null) Thread.sleep(10)
        }
        val started = assertNotNull(intent)
        assertEquals(listOf("/tmp/page-1.png"), started.getStringArrayExtra("image_paths")!!.toList())
        // The image path is the input shape that crashed OpenAssistant:
        // many-page PDFs arrive as page images through this same extra,
        // with the receiver that must be the plain framework class.
        assertPlainFrameworkReceiver(started)
        assertFalse(deferred.isCompleted)
        deferred.cancel()
    }

    @Test fun closeIsNoOp() = runBlocking {
        OpenAssistant(app).close()
        OpenAssistant(app).close()
    }

    @Test fun secureResultReceiverForwards() {
        var gotCode: Int? = null
        var gotData: Bundle? = null
        val receiver = SecureResultReceiver(null) { code, data -> gotCode = code; gotData = data }
        val bundle = Bundle().apply { putString("k", "v") }
        receiver.send(3, bundle)
        assertEquals(3, gotCode)
        assertEquals("v", gotData!!.getString("k"))
        receiver.send(0, null)
        assertEquals(0, gotCode)
        assertNull(gotData)
    }

    @Test fun exceptionsCarryMessages() {
        assertEquals(
            "OpenAssistant app is not installed on this device",
            AssistantNotInstalledException().message,
        )
        assertEquals("custom", AssistantException("custom").message)
        assertTrue(AssistantNotInstalledException() is Exception)
    }
}
