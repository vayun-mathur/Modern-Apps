package com.vayunmathur.taxi

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import com.vayunmathur.library.network.RawResponse
import com.vayunmathur.library.network.SimpleResponse
import com.vayunmathur.taxi.data.LatLng
import com.vayunmathur.taxi.data.Place
import com.vayunmathur.taxi.data.lyft.LyftTokenStore
import com.vayunmathur.taxi.data.lyft.PendingRideOffer
import com.vayunmathur.taxi.data.lyft.TokenSealer
import com.vayunmathur.taxi.data.uber.UberSession
import com.vayunmathur.taxi.network.TaxiHttp
import com.vayunmathur.taxi.network.lyft.LyftAuth
import com.vayunmathur.taxi.network.lyft.LyftToken
import com.vayunmathur.taxi.notifications.RideLiveUpdate
import com.vayunmathur.taxi.notifications.RideTrackingService
import com.vayunmathur.taxi.platform.location.LocationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Deterministic, fail-closed HTTP interceptor for `:taxi` instrumented E2E tests.
 *
 * Every request through [TaxiHttp.execute] and [TaxiHttp.performRequest] is intercepted
 * in-process — no live Lyft, Uber, or Stripe request can ever leave the device.
 */
class TaxiFakeHttp {
    data class RecordedCall(
        val url: String,
        val method: String,
        val headers: Map<String, *>,
        val body: Any?,
    )

    val calls = CopyOnWriteArrayList<RecordedCall>()
    private val rawRoutes =
        CopyOnWriteArrayList<Pair<(RecordedCall) -> Boolean, suspend (RecordedCall) -> RawResponse>>()
    private val simpleRoutes =
        CopyOnWriteArrayList<Pair<(RecordedCall) -> Boolean, suspend (RecordedCall) -> SimpleResponse>>()

    fun onRaw(
        urlContains: String,
        method: String? = null,
        handler: suspend (RecordedCall) -> RawResponse,
    ) {
        val matcher: (RecordedCall) -> Boolean = { call ->
            call.url.contains(urlContains) && (method == null || call.method.equals(method, ignoreCase = true))
        }
        rawRoutes.add(0, matcher to handler)
    }

    fun onSimple(
        urlContains: String,
        method: String? = null,
        handler: suspend (RecordedCall) -> SimpleResponse,
    ) {
        val matcher: (RecordedCall) -> Boolean = { call ->
            call.url.contains(urlContains) && (method == null || call.method.equals(method, ignoreCase = true))
        }
        simpleRoutes.add(0, matcher to handler)
    }

    fun install() {
        calls.clear()
        rawRoutes.clear()
        simpleRoutes.clear()
        TaxiHttp.executeOverride = { url, method, headers, body, _ ->
            val call = RecordedCall(url, method, headers, body)
            calls += call
            rawRoutes.firstOrNull { it.first(call) }?.second?.invoke(call)
                ?: raw(404, """{"error":"unstubbed_e2e_route"}""", url = url)
        }
        TaxiHttp.performOverride = { url, method, headers, body ->
            val call = RecordedCall(url, method, headers, body)
            calls += call
            simpleRoutes.firstOrNull { it.first(call) }?.second?.invoke(call)
                ?: simple(404, """{"error":"unstubbed_e2e_route"}""", url = url)
        }
    }

    fun uninstall() {
        TaxiHttp.executeOverride = null
        TaxiHttp.performOverride = null
    }

    fun callsTo(
        urlContains: String,
        method: String? = null,
    ): List<RecordedCall> =
        calls.filter { call ->
            call.url.contains(urlContains) && (method == null || call.method.equals(method, ignoreCase = true))
        }

    fun raw(
        status: Int,
        body: String,
        contentType: String = "application/json",
        url: String = "",
    ): RawResponse =
        RawResponse(
            status = status,
            statusMessage = if (status in 200..299) "OK" else "Error",
            bytes = body.toByteArray(Charsets.UTF_8),
            headers = mapOf("Content-Type" to listOf(contentType)),
            url = url,
        )

    fun simple(
        status: Int,
        body: String,
        url: String = "",
    ): SimpleResponse =
        SimpleResponse(
            status = status,
            statusMessage = if (status in 200..299) "OK" else "Error",
            body = body,
            headers = emptyMap(),
            url = url,
        )
}

/** Deterministic in-process sealer so tests never depend on emulator AndroidKeyStore state. */
private object TestTokenSealer : TokenSealer {
    private const val PREFIX = "e2e-v1:"

    override fun seal(plain: String): String = PREFIX + plain

    override fun unseal(stored: String): String? =
        if (stored.startsWith(PREFIX)) stored.removePrefix(PREFIX) else stored

    override fun isSealed(stored: String): Boolean = stored.startsWith(PREFIX)
}

/**
 * JUnit rule that isolates every `:taxi` E2E test:
 * - grants requested runtime permissions once per instrumentation process
 * - installs a fail-closed [TaxiFakeHttp] and offline [LocationProvider] stubs
 * - clears Lyft/Uber DataStores, pending offers, cached client tokens, and foreground tracking
 * - finishes all activities before uninstalling stubs so no background poll hits the live network
 */
class TaxiE2eRule : TestWatcher() {
    val http = TaxiFakeHttp()
    val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    val targetContext: Context get() = instrumentation.targetContext
    val packageName: String get() = targetContext.packageName
    val device: UiDevice get() = UiDevice.getInstance(instrumentation)

    override fun starting(description: Description) {
        grantPermissionsOnce()
        finishAllActivities()
        RideTrackingService.stop(targetContext)
        RideLiveUpdate.cancel(targetContext)
        LyftTokenStore.sealerForTest = TestTokenSealer
        LyftAuth.resetClientTokenForTest()
        http.install()
        stubLocation(current = null, search = { emptyList() })
        clearStores()
    }

    override fun finished(description: Description) {
        finishAllActivities()
        RideTrackingService.stop(targetContext)
        RideLiveUpdate.cancel(targetContext)
        clearStores()
        LyftAuth.resetClientTokenForTest()
        LocationProvider.currentOverride = null
        LocationProvider.searchOverride = null
        LocationProvider.describeOverride = null
        http.uninstall()
        LyftTokenStore.sealerForTest = null
    }

    fun stubLocation(
        current: LatLng? = null,
        describe: Place = TaxiE2eFixtures.PICKUP_GPS,
        search: suspend (String) -> List<Place> = { emptyList() },
    ) {
        LocationProvider.currentOverride = { current }
        LocationProvider.describeOverride = { _, _ -> describe }
        LocationProvider.searchOverride = { _, q -> search(q) }
    }

    fun seedLyftSignedIn(token: LyftToken = TaxiE2eFixtures.TEST_LYFT_TOKEN) {
        runBlocking { LyftTokenStore(targetContext).save(token) }
    }

    fun seedPendingRide(offer: PendingRideOffer) {
        runBlocking { LyftTokenStore(targetContext).savePendingRide(offer) }
    }

    fun seedUberSignedIn(signedIn: Boolean) {
        runBlocking { UberSession(targetContext).setSignedIn(signedIn) }
    }

    fun isLyftSignedIn(): Boolean = runBlocking { LyftTokenStore(targetContext).isSignedIn() }

    fun pendingRide(): PendingRideOffer? = runBlocking { LyftTokenStore(targetContext).pendingRide() }

    fun launchRideHome() {
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        waitText(TaxiE2eFixtures.DESTINATION_LABEL)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.findObject(By.text(TaxiE2eFixtures.GATE_TITLE)),
        )
    }

    fun launchBookingDeepLink(deepLink: String) {
        val intent =
            Intent(Intent.ACTION_VIEW, Uri.parse(deepLink))
                .setPackage(packageName)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        waitText(TaxiE2eFixtures.DESTINATION_LABEL)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.findObject(By.text(TaxiE2eFixtures.GATE_TITLE)),
        )
    }

    fun launchTrackRideDeepLink(rideId: String) {
        val intent =
            Intent(targetContext, MainActivity::class.java)
                .putExtra(RideLiveUpdate.EXTRA_TRACK_RIDE_ID, rideId)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        waitText(TaxiE2eFixtures.TRACK_RIDE)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.findObject(By.text(TaxiE2eFixtures.GATE_TITLE)),
        )
    }

    private fun clearA11yCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.clearCache()
        }
    }

    private fun pollObject(
        selector: BySelector,
        timeoutMs: Long,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            clearA11yCache()
            device.findObject(selector)?.let { return it }
            if (SystemClock.uptimeMillis() >= deadline) return null
            SystemClock.sleep(POLL_MS)
        }
    }

    fun waitText(
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = pollObject(By.text(text), timeoutMs)
        assertNotNull("expected text never appeared: '$text'", obj)
        return obj!!
    }

    fun waitTextContains(
        substring: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = pollObject(By.textContains(substring), timeoutMs)
        assertNotNull("expected substring never appeared: '$substring'", obj)
        return obj!!
    }

    fun waitDesc(
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = pollObject(By.pkg(packageName).desc(desc), timeoutMs)
        assertNotNull("expected contentDescription never appeared: '$desc'", obj)
        return obj!!
    }

    fun waitGone(
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var gone = false
        while (true) {
            clearA11yCache()
            if (device.findObject(By.text(text)) == null) {
                gone = true
                break
            }
            if (SystemClock.uptimeMillis() >= deadline) break
            SystemClock.sleep(POLL_MS)
        }
        assertTrue("expected text to disappear: '$text'", gone)
    }

    fun waitUntil(
        timeoutMs: Long = TIMEOUT_MS,
        message: String,
        predicate: () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            if (predicate()) return
            SystemClock.sleep(POLL_MS)
        }
        clearA11yCache()
        assertTrue(message, predicate())
    }

    fun clickText(text: String) {
        val target = waitText(text)
        clickObject(target)
    }

    fun clickDesc(desc: String) {
        val target = waitDesc(desc)
        clickObject(target)
    }

    /** Clicks [buttonText] scoped strictly to the dialog window containing [dialogTitle]. */
    fun clickInDialog(
        dialogTitle: String,
        buttonText: String,
    ) {
        val root = dialogRoot(dialogTitle)
        val button = root.findObject(By.text(buttonText))
        assertNotNull("button '$buttonText' not found in dialog '$dialogTitle'", button)
        clickObject(button!!)
    }

    /** Returns every EditText inside the dialog window containing [dialogTitle]. */
    fun dialogEditTexts(
        dialogTitle: String,
        expectedMinCount: Int,
    ): List<UiObject2> {
        val root = dialogRoot(dialogTitle)
        val fields = root.findObjects(By.clazz(EDIT_TEXT_CLASS))
        assertTrue(
            "expected at least $expectedMinCount EditTexts in dialog '$dialogTitle', found ${fields.size}",
            fields.size >= expectedMinCount,
        )
        return fields
    }

    fun editTexts(expectedMinCount: Int): List<UiObject2> {
        var found: List<UiObject2> = emptyList()
        waitUntil(message = "expected at least $expectedMinCount EditTexts") {
            found = device.findObjects(By.clazz(EDIT_TEXT_CLASS))
            found.size >= expectedMinCount
        }
        return found
    }

    fun assertAppInForeground() {
        assertEquals(packageName, device.currentPackageName)
    }

    private fun dialogRoot(dialogTitle: String): UiObject2 {
        var current = waitText(dialogTitle)
        while (true) {
            val parent = current.parent ?: return current
            current = parent
        }
    }

    private fun clickObject(obj: UiObject2) {
        var candidate: UiObject2? = obj
        while (candidate != null) {
            if (candidate.isClickable) {
                val clickable = candidate
                waitUntil(message = "clickable control stayed disabled") { clickable.isEnabled }
                clickable.click()
                device.waitForIdle(IDLE_MS)
                return
            }
            candidate = candidate.parent
        }
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        device.waitForIdle(IDLE_MS)
    }

    private fun clearStores() {
        runBlocking {
            LyftTokenStore(targetContext).clear()
            UberSession(targetContext).clear()
        }
    }

    private fun finishAllActivities() {
        instrumentation.runOnMainSync {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            val activeStages = listOf(Stage.RESUMED, Stage.PAUSED, Stage.STARTED, Stage.CREATED, Stage.STOPPED)
            for (stage in activeStages) {
                for (activity in monitor.getActivitiesInStage(stage)) {
                    if (!activity.isFinishing) activity.finish()
                }
            }
        }
        instrumentation.waitForIdleSync()
    }

    private fun grantPermissionsOnce() {
        if (!permissionsGranted.compareAndSet(false, true)) return
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        pkg: String,
    ) {
        val info =
            try {
                packageManager.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $pkg not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $permission").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(pkg)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    companion object {
        const val TIMEOUT_MS = 15_000L
        const val IDLE_MS = 2_000L
        const val POLL_MS = 100L
        const val EDIT_TEXT_CLASS = "android.widget.EditText"

        private val permissionsGranted = AtomicBoolean(false)
        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
