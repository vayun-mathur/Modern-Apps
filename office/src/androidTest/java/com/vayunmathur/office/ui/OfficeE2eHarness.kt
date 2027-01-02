package com.vayunmathur.office.ui

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.e2ee.E2eeKeyStore
import com.vayunmathur.e2ee.PqcIdentity
import com.vayunmathur.library.ui.odf.OdfContentBlock
import com.vayunmathur.library.ui.odf.OdfDocument
import com.vayunmathur.library.ui.odf.OdfParagraph
import com.vayunmathur.library.ui.odf.OdfSpan
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.office.MainActivity
import com.vayunmathur.office.data.OfficePrefs
import com.vayunmathur.office.data.odf.OdfWriter
import com.vayunmathur.office.platform.OfficeDocMeta
import com.vayunmathur.office.platform.OfficeDocTombstones
import com.vayunmathur.office.sync.OfficeSync
import com.vayunmathur.office.sync.OfficeWsTransport
import kotlinx.coroutines.runBlocking
import java.io.IOException
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.File

/**
 * Shared deterministic UiAutomator harness for `:office` E2E tests.
 *
 * Uses [SystemClock.uptimeMillis] for every polling deadline and exposes
 * offline-safe fixture helpers for local documents (`files/documents/`),
 * preferences (`OfficePrefs`), and cached online state (`DataStoreUtils` +
 * `OfficeSync.wsTransport` stub).
 */
abstract class OfficeE2eHarness {
    protected val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    protected val device: UiDevice get() = UiDevice.getInstance(instrumentation)
    protected val targetContext: Context get() = instrumentation.targetContext
    protected val packageName: String get() = targetContext.packageName

    protected fun launch() {
        grantAll()
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertGateAbsent()
    }

    protected fun launchWithFile(
        file: File,
        mimeType: String = "*/*",
    ) {
        grantAll()
        val intent =
            Intent(Intent.ACTION_VIEW).apply {
                setClass(targetContext, MainActivity::class.java)
                setDataAndType(Uri.fromFile(file), mimeType)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        targetContext.startActivity(intent)
        assertGateAbsent()
    }

    protected fun createTextFixture(
        fileName: String,
        content: String,
    ): File {
        val dir = File(targetContext.filesDir, "documents").apply { mkdirs() }
        return File(dir, fileName).apply { writeText(content, Charsets.UTF_8) }
    }

    protected fun createOdtFixture(
        fileName: String,
        title: String,
        lines: List<String>,
    ): File {
        val dir = File(targetContext.filesDir, "documents").apply { mkdirs() }
        val file = File(dir, fileName)
        val doc =
            OdfDocument.TextDocument(
                title = title,
                content =
                    lines.map { line ->
                        OdfContentBlock.Paragraph(OdfParagraph(listOf(OdfSpan(text = line))))
                    },
            )
        OdfWriter.save(targetContext, null, doc, Uri.fromFile(file))
        return file
    }

    protected fun seedOnlineState(
        docs: List<OfficeDocMeta>,
        requests: List<OfficeSync.JoinRequest> = emptyList(),
        deviceId: String = DETERMINISTIC_DEVICE_ID,
    ) {
        // Prevent any network calls or timeouts while offline.
        OfficeSync.wsTransport = OfficeWsTransport { _, _ -> throw IOException("offline e2e harness") }
        val ds = DataStoreUtils.getInstance(targetContext)
        runBlocking {
            ds.removeKeys(ONLINE_DATASTORE_KEYS)
            val store =
                object : E2eeKeyStore {
                    override suspend fun getBytes(name: String): ByteArray? = ds.getByteArrayAwait(name)

                    override suspend fun setBytes(
                        name: String,
                        value: ByteArray,
                        onlyIfAbsent: Boolean,
                    ) = ds.setByteArray(name, value, onlyIfAbsent)
                }
            PqcIdentity.loadOrCreate(store, "office")
            ds.setString("officeDeviceId", deviceId)
            ds.setString("officeDocsIndex", FIXTURE_JSON.encodeToString(docs))
            ds.setString("officePendingRequests", FIXTURE_JSON.encodeToString(requests))
        }
    }

    protected fun clearOnlineState() {
        OfficeSync.wsTransport = null
        val ds = DataStoreUtils.getInstance(targetContext)
        runBlocking { ds.removeKeys(ONLINE_DATASTORE_KEYS) }
    }

    protected fun resetPreferences() {
        OfficePrefs.clearRecentFiles(targetContext)
        OfficePrefs.saveSettings(
            context = targetContext,
            autoSave = true,
            autoSaveInterval = 60,
            defaultFontSize = 16f,
            documentThemeModeName = "UNCHANGED",
        )
    }

    protected fun assertGateAbsent() {
        assertNull(
            "permission gate showing",
            device.wait(Until.findObject(By.text(GATE)), GATE_MS),
        )
    }

    protected fun assertInForeground() {
        assertEquals(packageName, device.currentPackageName)
    }

    protected fun grantAll() {
        val ua: UiAutomation = instrumentation.uiAutomation
        val pm: PackageManager = targetContext.packageManager
        val info =
            try {
                pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $packageName $p").close()
            } catch (_: Exception) {
                // Not headlessly grantable.
            }
        }
        for (cmd in SPECIAL) {
            try {
                ua.executeShellCommand(cmd.format(packageName)).close()
            } catch (_: Exception) {
                // Appop unavailable on this API level.
            }
        }
    }

    protected fun clearA11yCache() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.clearCache()
        }
    }

    /**
     * Checks enabled state on a Material3 button/icon-button control, walking up to its
     * clickable ancestor (which carries `enabled=false` while inner icon/text nodes stay enabled).
     */
    protected fun isControlEnabled(node: UiObject2?): Boolean {
        var cur = node ?: return false
        repeat(4) {
            if (!cur.isEnabled) return false
            if (cur.isClickable) return true
            cur = cur.parent ?: return true
        }
        return true
    }

    protected fun waitText(
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            device.findObject(By.text(text))?.let { return it }
            SystemClock.sleep(POLL_MS)
        }
        clearA11yCache()
        val obj = device.findObject(By.text(text))
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    protected fun waitTextContains(
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            device.findObject(By.textContains(text))?.let { return it }
            SystemClock.sleep(POLL_MS)
        }
        clearA11yCache()
        val obj = device.findObject(By.textContains(text))
        assertNotNull("never appeared (contains): $text", obj)
        return obj!!
    }

    protected fun waitDesc(
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val selector = if (desc == "Back") By.pkg(packageName).desc(desc) else By.desc(desc)
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            device.findObject(selector)?.let { return it }
            SystemClock.sleep(POLL_MS)
        }
        clearA11yCache()
        val obj = device.findObject(selector)
        assertNotNull("never appeared desc: $desc", obj)
        return obj!!
    }

    protected fun waitDescContains(
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            device.findObject(By.descContains(desc))?.let { return it }
            SystemClock.sleep(POLL_MS)
        }
        clearA11yCache()
        val obj = device.findObject(By.descContains(desc))
        assertNotNull("never appeared desc (contains): $desc", obj)
        return obj!!
    }

    protected fun waitGoneText(
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            if (device.findObject(By.text(text)) == null) return
            SystemClock.sleep(POLL_MS)
        }
        clearA11yCache()
        assertTrue("still present: $text", device.findObject(By.text(text)) == null)
    }

    protected fun waitGoneTextContains(
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            if (device.findObject(By.textContains(text)) == null) return
            SystemClock.sleep(POLL_MS)
        }
        clearA11yCache()
        assertTrue("still present (contains): $text", device.findObject(By.textContains(text)) == null)
    }

    protected fun waitAny(
        vararg texts: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): String {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            for (t in texts) {
                if (device.findObject(By.text(t)) != null) return t
            }
            SystemClock.sleep(POLL_MS)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    protected fun waitUntil(
        message: String,
        timeoutMs: Long = TIMEOUT_MS,
        predicate: () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            if (predicate()) return
            SystemClock.sleep(POLL_MS)
        }
        clearA11yCache()
        if (predicate()) return
        throw AssertionError("condition never became true: $message")
    }

    protected fun clickText(text: String) {
        val obj = waitText(text)
        val clickable = device.wait(Until.findObject(By.clickable(true).hasDescendant(By.text(text))), 1_500L)
        if (clickable != null) {
            clickable.click()
        } else {
            val b = obj.visibleBounds
            device.click(b.centerX(), b.centerY())
        }
        SystemClock.sleep(SETTLE_MS)
    }

    /**
     * Clicks a clickable button labelled [text], avoiding non-clickable dialog titles
     * that share the exact same label (e.g. DeleteOnlineDocumentDialog's "Delete document"
     * and "Remove" title + confirm button).
     */
    protected fun clickDialogAction(text: String) {
        waitText(text)
        val clickable =
            device
                .findObjects(By.clickable(true).hasDescendant(By.text(text)))
                .orEmpty()
                .ifEmpty { device.findObjects(By.text(text).clickable(true)).orEmpty() }
                .maxByOrNull { it.visibleBounds.bottom }
        if (clickable != null) {
            clickable.click()
        } else {
            val bottomMost =
                device
                    .findObjects(By.text(text))
                    .orEmpty()
                    .maxByOrNull { it.visibleBounds.bottom }
            assertNotNull("dialog action missing: $text", bottomMost)
            val b = bottomMost!!.visibleBounds
            device.click(b.centerX(), b.centerY())
        }
        SystemClock.sleep(SETTLE_MS)
    }

    protected fun clickDesc(desc: String) {
        val obj = waitDesc(desc)
        val b = obj.visibleBounds
        device.click(b.centerX(), b.centerY())
        SystemClock.sleep(SETTLE_MS)
    }

    protected fun clickObject(obj: UiObject2) {
        val b = obj.visibleBounds
        device.click(b.centerX(), b.centerY())
        SystemClock.sleep(SETTLE_MS)
    }

    /**
     * Clicks an item in an open Compose DropdownMenu, scrolling vertically inside the
     * menu if the item sits below the fold on a phone viewport.
     */
    protected fun clickMenuItem(text: String) {
        clearA11yCache()
        val immediate = device.wait(Until.findObject(By.text(text)), 1_500L)
        if (immediate != null) {
            clickText(text)
            return
        }
        val x = (device.displayWidth * 0.35f).toInt()
        val startY = (device.displayHeight * 0.65f).toInt()
        val endY = (device.displayHeight * 0.25f).toInt()
        repeat(6) {
            device.swipe(x, startY, x, endY, 18)
            SystemClock.sleep(300L)
            clearA11yCache()
            if (device.findObject(By.text(text)) != null) {
                clickText(text)
                return
            }
        }
        clickText(text)
    }

    /**
     * Horizontally scrolls the toolbar row containing [barY] until a node matching
     * [targetDesc] is visible and returns it.
     */
    protected fun scrollRowToDesc(
        barY: Int,
        targetDesc: String,
    ): UiObject2 {
        clearA11yCache()
        device.findObject(By.desc(targetDesc))?.let { return it }
        val leftX = (device.displayWidth * 0.15f).toInt()
        val rightX = (device.displayWidth * 0.85f).toInt()
        repeat(6) {
            device.swipe(rightX, barY, leftX, barY, 18)
            SystemClock.sleep(300L)
            clearA11yCache()
            device.findObject(By.desc(targetDesc))?.let { return it }
        }
        repeat(6) {
            device.swipe(leftX, barY, rightX, barY, 18)
            SystemClock.sleep(300L)
            clearA11yCache()
            device.findObject(By.desc(targetDesc))?.let { return it }
        }
        return waitDesc(targetDesc, 3_000L)
    }

    /**
     * Horizontally scrolls the toolbar row containing [barY] until a node matching
     * [targetText] is visible and returns it.
     */
    protected fun scrollRowToText(
        barY: Int,
        targetText: String,
    ): UiObject2 {
        clearA11yCache()
        device.findObject(By.text(targetText))?.let { return it }
        val leftX = (device.displayWidth * 0.15f).toInt()
        val rightX = (device.displayWidth * 0.85f).toInt()
        repeat(6) {
            device.swipe(rightX, barY, leftX, barY, 18)
            SystemClock.sleep(300L)
            clearA11yCache()
            device.findObject(By.text(targetText))?.let { return it }
        }
        repeat(6) {
            device.swipe(leftX, barY, rightX, barY, 18)
            SystemClock.sleep(300L)
            clearA11yCache()
            device.findObject(By.text(targetText))?.let { return it }
        }
        return waitText(targetText, 3_000L)
    }

    protected fun scrollVerticallyToText(text: String): UiObject2 {
        clearA11yCache()
        device.findObject(By.text(text))?.let { return it }
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 0.65f).toInt()
        val endY = (device.displayHeight * 0.30f).toInt()
        repeat(6) {
            device.swipe(x, startY, x, endY, 18)
            SystemClock.sleep(300L)
            clearA11yCache()
            device.findObject(By.text(text))?.let { return it }
        }
        return waitText(text, 3_000L)
    }

    protected fun findEditTextsSortedByTop(): List<UiObject2> {
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT)), TIMEOUT_MS).orEmpty()
        assertTrue("expected at least one EditText", fields.isNotEmpty())
        return fields.sortedBy { it.visibleBounds.top }
    }

    protected fun setFieldAtRank(
        rankByTop: Int,
        value: String,
    ) {
        val fields = findEditTextsSortedByTop()
        assertTrue("missing EditText rank $rankByTop of ${fields.size}", fields.size > rankByTop)
        val field = fields[rankByTop]
        field.click()
        SystemClock.sleep(250L)
        field.setText(value)
        SystemClock.sleep(400L)
    }

    protected fun setFieldByCurrentText(
        currentText: String,
        value: String,
    ) {
        val field = device.wait(Until.findObject(By.clazz(EDIT_TEXT).text(currentText)), TIMEOUT_MS)
        assertNotNull("no EditText with text '$currentText'", field)
        field!!.click()
        SystemClock.sleep(250L)
        field.setText(value)
        SystemClock.sleep(400L)
    }

    /**
     * Focuses a Material3 TextField by clicking its [labelOrPlaceholder] text, then sets
     * the text on the focused (or bounds-overlapping) EditText. Safe even when an underlying
     * document window also contains an EditText.
     */
    protected fun setFieldByLabel(
        labelOrPlaceholder: String,
        value: String,
    ) {
        val label = waitText(labelOrPlaceholder)
        val labelBounds = label.visibleBounds
        clearA11yCache()
        val directMatch =
            device.findObject(By.clazz(EDIT_TEXT).hasDescendant(By.text(labelOrPlaceholder)))
                ?: device
                    .findObjects(By.clazz(EDIT_TEXT))
                    .orEmpty()
                    .minByOrNull { kotlin.math.abs(it.visibleBounds.centerY() - labelBounds.centerY()) }
        if (directMatch != null) {
            val b = directMatch.visibleBounds
            device.click(b.centerX(), b.centerY())
            SystemClock.sleep(300L)
            directMatch.setText(value)
            SystemClock.sleep(400L)
            return
        }
        device.click(labelBounds.centerX(), labelBounds.centerY())
        SystemClock.sleep(350L)
        clearA11yCache()
        val target =
            device
                .findObjects(By.clazz(EDIT_TEXT))
                .orEmpty()
                .minByOrNull { kotlin.math.abs(it.visibleBounds.centerY() - labelBounds.centerY()) }
                ?: device.wait(Until.findObject(By.clazz(EDIT_TEXT).focused(true)), 3_000L)
        assertNotNull("no EditText found for label '$labelOrPlaceholder'", target)
        target!!.setText(value)
        SystemClock.sleep(400L)
    }

    /**
     * Clicks the Delete icon button on the online document row whose title is [docTitle].
     */
    protected fun clickDeleteIconForRow(docTitle: String) {
        val titleObj = waitText(docTitle)
        val rowY = titleObj.visibleBounds.centerY()
        val deletes = device.wait(Until.findObjects(By.desc("Delete")), TIMEOUT_MS).orEmpty()
        assertTrue("no Delete buttons visible for $docTitle", deletes.isNotEmpty())
        val match = deletes.minByOrNull { kotlin.math.abs(it.visibleBounds.centerY() - rowY) }!!
        clickObject(match)
    }

    protected companion object {
        const val TIMEOUT_MS = 20_000L
        const val GATE_MS = 5_000L
        const val POLL_MS = 250L
        const val SETTLE_MS = 500L
        const val GATE = "Grant Required Permissions"
        const val EDIT_TEXT = "android.widget.EditText"
        const val DETERMINISTIC_DEVICE_ID = "e2e-office-device-0001"
        const val DETERMINISTIC_DOC_KEY_B64 = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="

        val FIXTURE_JSON = Json { ignoreUnknownKeys = true }

        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )

        val ONLINE_DATASTORE_KEYS =
            listOf(
                "officeKemPub",
                "officeKemPriv",
                "officeDsaPub",
                "officeDsaPriv",
                "officeDeviceId",
                "officeDocsIndex",
                "officePendingRequests",
                "officeInboxCursor",
                OfficeDocTombstones.KEY,
            )
    }
}
