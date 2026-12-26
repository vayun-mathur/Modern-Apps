package com.vayunmathur.updater.ui

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.updater.domain.OtaArtifacts
import com.vayunmathur.updater.platform.SystemBuild
import com.vayunmathur.updater.platform.UpdateChecker
import com.vayunmathur.updater.platform.UpdaterPreferences
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.security.Principal
import java.security.cert.Certificate
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HttpsURLConnection
import kotlin.math.abs

/**
 * Deterministic in-memory [HttpsURLConnection] for instrumentation tests so
 * every OTA check state (checking, up to date, update available, offline I/O
 * failure, HTTP 404/5xx, captive-portal HTML) runs offline on headless
 * `Medium_Phone` without real network traffic or mutating emulator globals.
 */
internal class E2eFakeHttpsConnection(
    url: URL,
    private val code: Int = 200,
    private val body: ByteArray = ByteArray(0),
    private val failOnResponse: Boolean = false,
    private val onRequest: (() -> Unit)? = null,
) : HttpsURLConnection(url) {
    override fun getResponseCode(): Int {
        onRequest?.invoke()
        if (failOnResponse) throw IOException("simulated offline network failure")
        return code
    }

    override fun getInputStream(): InputStream {
        if (failOnResponse) throw IOException("simulated offline network failure")
        return ByteArrayInputStream(body)
    }

    override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))

    override fun getContentLengthLong(): Long = body.size.toLong()

    override fun connect() = Unit

    override fun disconnect() = Unit

    override fun usingProxy(): Boolean = false

    override fun getCipherSuite(): String = "TLS_E2E_FAKE"

    override fun getLocalCertificates(): Array<Certificate> = emptyArray()

    override fun getServerCertificates(): Array<Certificate> = emptyArray()

    override fun getPeerPrincipal(): Principal = Principal { "e2e-fake-peer" }
}

/**
 * Shared deterministic setup, DataStore seeding/reset, network override, and
 * UiAutomator polling helpers for `:updater` E2E tests.
 */
internal object UpdaterE2eFixture {
    const val TIMEOUT_MS = 20_000L
    const val SHORT_TIMEOUT_MS = 5_000L
    const val SETTLE_MS = 600L
    const val POLL_MS = 200L

    const val ACTION_SYSTEM_UPDATE = "android.settings.SYSTEM_UPDATE_SETTINGS"
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

    const val APP_NAME = "System update"
    const val LOADING_STATUS = "Loading update status…"
    const val NOT_CHECKED = "Not checked yet"
    const val CHECKING = "Checking for updates…"
    const val UP_TO_DATE = "Your system is up to date"
    const val CHECK_FAILED = "Could not check for updates"
    const val UPDATE_AVAILABLE_PREFIX = "Update available: "
    const val CURRENT_BUILD_PREFIX = "Current build "
    const val BUILD_UNKNOWN = "Current build unknown"
    const val CHECK_NOW = "Check now"

    const val PREFERENCES = "Update preferences"
    const val AUTO_INSTALL = "Install updates automatically"
    const val AUTO_INSTALL_DESC = "Install in the background and restart when idle"
    const val METERED = "Use mobile data"
    const val METERED_DESC = "Allow downloads on metered networks (1+ GB)"

    const val REASON_CANNOT_READ_BUILD = "cannot read the running build"
    const val REASON_CANNOT_READ_DEVICE = "cannot read the device name"
    const val REASON_COULD_NOT_REACH_PREFIX = "could not reach "
    const val REASON_NOT_METADATA_LINE = "server did not return a metadata line"

    const val FIXED_LAST_CHECKED_MS = 1_786_500_000_000L
    const val FUTURE_BUILD = "2099123100"
    const val FUTURE_BUILD_DATE_OFFSET_SEC = 86_400L
    const val FALLBACK_FUTURE_DATE_SEC = 4_102_444_800L

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    fun targetContext(): Context = InstrumentationRegistry.getInstrumentation().targetContext

    fun packageName(): String = targetContext().packageName

    fun device(): UiDevice = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    /**
     * True when the test device/emulator allows reading `ro.build.version.incremental`,
     * `ro.build.date.utc`, and a safe `ro.product.device` so [UpdateChecker.check]
     * reaches the HTTPS fetch seam instead of failing closed beforehand.
     */
    fun canReachNetworkCheck(): Boolean {
        val current = SystemBuild.current() ?: return false
        val device = SystemBuild.device()
        return current.build.isNotEmpty() &&
            current.buildDateUtcSeconds > 0L &&
            device.isNotEmpty() &&
            OtaArtifacts.isSafePathSegment(device)
    }

    /** Reset DataStore keys and the network test seam so every test starts clean. */
    fun resetState(context: Context = targetContext()) {
        UpdateChecker.connectionOverride = null
        val store = DataStoreUtils.getInstance(context)
        runBlocking {
            store.setBoolean(UpdaterPreferences.AUTO_INSTALL, true)
            store.setBoolean(UpdaterPreferences.METERED_ALLOWED, false)
            store.setLong(UpdaterPreferences.LAST_CHECKED, 0L)
            store.setString(UpdaterPreferences.AVAILABLE_BUILD, "")
            store.setLong(UpdaterPreferences.AVAILABLE_BUILD_DATE, 0L)
            store.setString(UpdaterPreferences.PENDING_REBOOT_BUILD, "")
            store.setString(UpdaterPreferences.DOWNLOAD_FILE, "")
            store.setString(UpdaterPreferences.FAILED_INCREMENTAL, "")
        }
    }

    fun seedState(
        context: Context = targetContext(),
        autoInstall: Boolean = true,
        meteredAllowed: Boolean = false,
        lastCheckedMillis: Long = 0L,
        availableBuild: String = "",
        availableBuildDateSec: Long = 0L,
    ) {
        val store = DataStoreUtils.getInstance(context)
        runBlocking {
            store.setBoolean(UpdaterPreferences.AUTO_INSTALL, autoInstall)
            store.setBoolean(UpdaterPreferences.METERED_ALLOWED, meteredAllowed)
            store.setLong(UpdaterPreferences.LAST_CHECKED, lastCheckedMillis)
            store.setString(UpdaterPreferences.AVAILABLE_BUILD, availableBuild)
            store.setLong(UpdaterPreferences.AVAILABLE_BUILD_DATE, availableBuildDateSec)
        }
    }

    fun installOfflineOverride(
        capturedUrl: AtomicReference<String>? = null,
        callCount: AtomicInteger? = null,
    ) {
        UpdateChecker.connectionOverride = { url ->
            capturedUrl?.set(url)
            callCount?.incrementAndGet()
            E2eFakeHttpsConnection(URL(url), failOnResponse = true)
        }
    }

    fun installHttpStatusOverride(
        statusCode: Int,
        capturedUrl: AtomicReference<String>? = null,
        callCount: AtomicInteger? = null,
    ) {
        UpdateChecker.connectionOverride = { url ->
            capturedUrl?.set(url)
            callCount?.incrementAndGet()
            E2eFakeHttpsConnection(URL(url), code = statusCode)
        }
    }

    fun installBodyOverride(
        body: String,
        capturedUrl: AtomicReference<String>? = null,
        callCount: AtomicInteger? = null,
        onRequest: (() -> Unit)? = null,
    ) {
        UpdateChecker.connectionOverride = { url ->
            capturedUrl?.set(url)
            callCount?.incrementAndGet()
            E2eFakeHttpsConnection(
                url = URL(url),
                code = 200,
                body = body.toByteArray(Charsets.UTF_8),
                onRequest = onRequest,
            )
        }
    }

    fun upToDateMetadataLine(): String {
        val current = SystemBuild.current()
        val device = SystemBuild.device().ifEmpty { "emu64x" }
        val date = current?.buildDateUtcSeconds ?: 1_000L
        return "2020010100 $date $device stable"
    }

    fun availableMetadataLine(targetBuild: String = FUTURE_BUILD): String {
        val current = SystemBuild.current()
        val device = SystemBuild.device().ifEmpty { "emu64x" }
        val date =
            if (current != null) {
                current.buildDateUtcSeconds + FUTURE_BUILD_DATE_OFFSET_SEC
            } else {
                FALLBACK_FUTURE_DATE_SEC
            }
        return "$targetBuild $date $device stable"
    }

    fun launchUpdater(waitForCheckNow: Boolean = true): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val ctx = instrumentation.targetContext
        val pkg = ctx.packageName
        grantAll(instrumentation.uiAutomation, ctx.packageManager, pkg)

        val intent =
            Intent(ACTION_SYSTEM_UPDATE)
                .setPackage(pkg)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)

        waitText(device, APP_NAME)
        waitText(device, PREFERENCES)
        if (waitForCheckNow) {
            waitText(device, CHECK_NOW)
        }
        assertNull(
            "permission gate should never appear in :updater",
            device.findObject(By.text(PERMISSION_GATE_TITLE)),
        )
        assertEquals(pkg, device.currentPackageName)
        return device
    }

    fun grantAll(
        ua: UiAutomation,
        pm: PackageManager,
        pkg: String,
    ) {
        val info =
            try {
                pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $pkg not installed", e)
            }
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $p").close()
            } catch (_: SecurityException) {
                // Signature/privileged permissions are not headlessly grantable on emulators.
            } catch (_: IOException) {
                // Shell pipe failed; content assertions below report any real breakage.
            }
        }
        for (cmd in SPECIAL_ACCESS_COMMANDS) {
            try {
                ua.executeShellCommand(cmd.format(pkg)).close()
            } catch (_: SecurityException) {
                // Appop unavailable on this release.
            } catch (_: IOException) {
                // Shell pipe failed.
            }
        }
    }

    fun waitText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), timeoutMs)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    fun waitTextContains(
        device: UiDevice,
        snippet: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = device.wait(Until.findObject(By.textContains(snippet)), timeoutMs)
        assertNotNull("never appeared (contains): $snippet", obj)
        return obj!!
    }

    fun waitTextOrContains(
        device: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            device.findObject(By.text(text))?.let { return it }
            device.findObject(By.textContains(text))?.let { return it }
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("never appeared (exact or contains): $text")
    }

    fun waitAny(
        device: UiDevice,
        vararg texts: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): String {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            for (t in texts) device.findObject(By.textContains(t))?.let { return t }
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun waitGone(
        device: UiDevice,
        text: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (device.findObject(By.text(text)) == null) return
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("expected to disappear but remained visible: $text")
    }

    fun clickText(
        device: UiDevice,
        text: String,
    ) {
        val obj = waitTextOrContains(device, text)
        clickCenter(device, obj)
    }

    fun clickCenter(
        device: UiDevice,
        obj: UiObject2,
    ) {
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(SETTLE_MS)
    }

    /**
     * Locates the checkable [UiObject2] representing a [com.vayunmathur.library.ui.SettingsSwitchRow]
     * regardless of whether Compose exposes merged text directly on the checkable row or on a
     * child/sibling node.
     */
    fun findSwitchForRow(
        device: UiDevice,
        rowTitle: String,
    ): UiObject2 {
        val rowNode = waitTextOrContains(device, rowTitle)
        if (rowNode.isCheckable) return rowNode

        var parent: UiObject2? = rowNode.parent
        while (parent != null) {
            if (parent.isCheckable) return parent
            parent = parent.parent
        }

        val checkables = device.findObjects(By.checkable(true)).orEmpty()
        checkables
            .firstOrNull { candidate ->
                candidate.text?.contains(rowTitle) == true ||
                    candidate.contentDescription?.contains(rowTitle) == true ||
                    candidate.hasObject(By.textContains(rowTitle))
            }?.let { return it }

        val rowY = rowNode.visibleBounds.centerY()
        val aligned = checkables.firstOrNull { abs(it.visibleBounds.centerY() - rowY) < 120 }
        assertNotNull("no checkable switch found for row: $rowTitle", aligned)
        return aligned!!
    }

    fun awaitSwitchState(
        device: UiDevice,
        rowTitle: String,
        expectedChecked: Boolean,
        expectedEnabled: Boolean = true,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var lastChecked: Boolean? = null
        var lastEnabled: Boolean? = null
        while (SystemClock.uptimeMillis() < deadline) {
            val node = findSwitchForRow(device, rowTitle)
            lastChecked = node.isChecked
            lastEnabled = node.isEnabled
            if (lastChecked == expectedChecked && lastEnabled == expectedEnabled) return
            Thread.sleep(POLL_MS)
        }
        throw AssertionError(
            "switch '$rowTitle' expected checked=$expectedChecked enabled=$expectedEnabled " +
                "but was checked=$lastChecked enabled=$lastEnabled",
        )
    }

    fun awaitDataStoreBoolean(
        key: String,
        default: Boolean,
        expected: Boolean,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ) {
        val store = DataStoreUtils.getInstance(targetContext())
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var actual = default
        while (SystemClock.uptimeMillis() < deadline) {
            actual = runBlocking { store.getBooleanAwait(key, default = default) }
            if (actual == expected) return
            Thread.sleep(POLL_MS)
        }
        assertEquals("DataStore boolean '$key' did not settle", expected, actual)
    }

    fun awaitDataStoreString(
        key: String,
        expected: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ) {
        val store = DataStoreUtils.getInstance(targetContext())
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var actual = ""
        while (SystemClock.uptimeMillis() < deadline) {
            actual = runBlocking { store.getStringAwait(key).orEmpty() }
            if (actual == expected) return
            Thread.sleep(POLL_MS)
        }
        assertEquals("DataStore string '$key' did not settle", expected, actual)
    }

    fun awaitDataStoreLong(
        key: String,
        predicate: (Long) -> Boolean,
        description: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ): Long {
        val store = DataStoreUtils.getInstance(targetContext())
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var actual = 0L
        while (SystemClock.uptimeMillis() < deadline) {
            actual = runBlocking { store.getLongAwait(key) ?: 0L }
            if (predicate(actual)) return actual
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("DataStore long '$key' failed condition ($description); last=$actual")
    }
}
