package com.vayunmathur.everysync.ui

import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import androidx.work.WorkManager
import com.vayunmathur.everysync.data.AccountConfig
import com.vayunmathur.everysync.data.AccountStore
import com.vayunmathur.everysync.data.EverysyncPrefs
import com.vayunmathur.everysync.data.VaultMeta
import com.vayunmathur.everysync.data.VaultStore
import com.vayunmathur.everysync.network.remote.RelaySync
import com.vayunmathur.everysync.provider.DataType
import com.vayunmathur.everysync.provider.ProviderRegistry
import com.vayunmathur.everysync.provider.SyncState
import com.vayunmathur.everysync.sync.SyncStatus
import com.vayunmathur.library.network.SimpleResponse
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.File
import java.io.IOException
import kotlin.io.encoding.Base64
import kotlin.math.abs

/**
 * Shared deterministic harness for `:everysync` instrumentation E2E tests.
 *
 * Uses [SystemClock.uptimeMillis] for every wait deadline, fixed deterministic
 * fixture constants, and an in-memory [InMemoryRelay] wired into
 * [RelaySync.transportForTest] so every test runs offline-reliably on headless
 * `Medium_Phone` with zero real network calls and zero cross-test state bleed.
 */
internal class EverySyncE2eHarness {
    val instrumentation: Instrumentation get() = InstrumentationRegistry.getInstrumentation()
    val device: UiDevice get() = UiDevice.getInstance(instrumentation)
    val targetContext: Context get() = instrumentation.targetContext
    val packageName: String get() = targetContext.packageName

    fun grantAll() {
        val ua = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val info =
            try {
                pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $packageName $permission").close()
            } catch (_: SecurityException) {
                // Not a headlessly grantable permission.
            } catch (_: IOException) {
                // Shell pipe failed; content assertions below report missing grants.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                ua.executeShellCommand(command.format(packageName)).close()
            } catch (_: SecurityException) {
                // Appop missing on this release.
            } catch (_: IOException) {
                // Ignore transient shell error.
            }
        }
    }

    fun resetAppState(
        extraVaultIds: List<String> = emptyList(),
        extraSyncingAccounts: List<String> = emptyList(),
    ) {
        runCatching {
            WorkManager
                .getInstance(targetContext)
                .cancelAllWork()
                .result
                .get()
        }
        runBlocking {
            val accountStore = AccountStore.getInstance(targetContext)
            val existingAccounts = accountStore.getAll()
            for (account in existingAccounts) {
                SyncStatus.finish(account.accountName)
                for (type in RELAY_TYPES) {
                    SyncState.set(targetContext, account.accountName, "e2ee_vault_$type", "")
                }
                accountStore.remove(account.accountName)
            }
            for (name in extraSyncingAccounts) {
                SyncStatus.finish(name)
            }

            val ds = DataStoreUtils.getInstance(targetContext)
            val vaultIds = (VaultStore.getAll(targetContext).map { it.vaultId } + extraVaultIds).distinct()
            for (vaultId in vaultIds) {
                ds.setString("everysync_requests:$vaultId", "")
                ds.setLong("snapshot_last_taken:$vaultId", 0L)
            }
            VaultStore.saveAll(targetContext, emptyList())
            ds.setString("snapshot_index", "")
            ds.setLong("everysync_inbox_cursor", 0L)
            File(targetContext.filesDir, "snapshots").deleteRecursively()

            EverysyncPrefs.setIntervalMinutes(targetContext, EverysyncPrefs.DEFAULT_INTERVAL_MINUTES)
            EverysyncPrefs.setWifiOnly(targetContext, false)
            EverysyncPrefs.setConflictPolicy(targetContext, EverysyncPrefs.CONFLICT_LWW)
        }
    }

    fun installRelay(transportDown: Boolean = false): InMemoryRelay {
        val relay = InMemoryRelay().apply { this.transportDown = transportDown }
        relay.install()
        if (!transportDown) {
            runBlocking {
                DataStoreUtils.getInstance(targetContext).setString("personalDeviceId", LOCAL_DEVICE_ID, true)
                val ok = RelaySync.init(targetContext)
                assertTrue("RelaySync.init failed against InMemoryRelay", ok)
                val selfB64 = Base64.encode(RelaySync.publicBundle)
                relay.registeredKeys[RelaySync.deviceId] = selfB64
                relay.registeredKeys[PEER_DEVICE_ID] = selfB64
            }
        }
        return relay
    }

    fun uninstallRelay() {
        RelaySync.transportForTest = null
    }

    fun localDeviceId(): String =
        RelaySync.deviceId.ifBlank {
            runBlocking { DataStoreUtils.getInstance(targetContext).getStringAwait("personalDeviceId").orEmpty() }
        }

    fun launch() {
        grantAll()
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        launchIntent(intent!!)
    }

    fun launchIntent(intent: Intent) {
        grantAll()
        intent.setPackage(packageName)
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull("permission gate showing", device.wait(Until.findObject(By.text(PERMISSION_GATE)), GATE_MS))
    }

    fun sendWarmIntent(intent: Intent) {
        intent.setPackage(packageName)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        targetContext.startActivity(intent)
        SystemClock.sleep(500)
    }

    fun seedAccount(
        accountName: String,
        providerId: String = ProviderRegistry.all.single().id,
        enabledTypes: Set<DataType> = ProviderRegistry.all.single().capabilities,
        lastSyncEpochMs: Long = 0L,
        lastSyncError: String? = null,
    ) {
        runBlocking {
            AccountStore.getInstance(targetContext).upsert(
                AccountConfig(
                    accountName = accountName,
                    providerId = providerId,
                    enabledTypes = enabledTypes,
                    lastSyncEpochMs = lastSyncEpochMs,
                    lastSyncError = lastSyncError,
                ),
            )
        }
    }

    fun seedVault(
        vaultId: String,
        dataType: String,
        title: String,
        isOwner: Boolean = true,
        ownerDeviceId: String = localDeviceId().ifBlank { LOCAL_DEVICE_ID },
        ownerKeyB64: String = "",
        bindToAccount: String? = null,
    ) {
        runBlocking {
            VaultStore.upsert(
                targetContext,
                VaultMeta(
                    vaultId = vaultId,
                    dataType = dataType,
                    title = title,
                    keyB64 = SEEDED_VAULT_KEY_B64,
                    ownerDeviceId = ownerDeviceId,
                    ownerKeyB64 = ownerKeyB64,
                    isOwner = isOwner,
                ),
            )
            if (bindToAccount != null) {
                SyncState.set(targetContext, bindToAccount, "e2ee_vault_$dataType", vaultId)
            }
        }
    }

    fun seedPendingRequests(
        vaultId: String,
        requests: List<Pair<String, String>>,
    ) {
        runBlocking {
            val encoded = Json.encodeToString(requests.map { (id, name) -> SeededRequest(id, name) })
            DataStoreUtils.getInstance(targetContext).setString("everysync_requests:$vaultId", encoded)
        }
    }

    fun clearAccessibilityCache() {
        runCatching { instrumentation.uiAutomation.clearCache() }
    }

    fun waitForObject(
        selector: BySelector,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            clearAccessibilityCache()
            device.findObject(selector)?.let { return it }
            if (SystemClock.uptimeMillis() >= deadline) return null
            SystemClock.sleep(POLL_MS)
        }
    }

    fun waitText(
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitForObject(By.text(text), timeoutMs)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    fun waitTextContains(
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitForObject(By.textContains(text), timeoutMs)
        assertNotNull("never appeared (contains): $text", obj)
        return obj!!
    }

    fun waitDesc(
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitForObject(By.pkg(packageName).desc(desc), timeoutMs)
        assertNotNull("never appeared desc: $desc", obj)
        return obj!!
    }

    fun findButtonByText(text: String): UiObject2? =
        try {
            clearAccessibilityCache()
            val containers =
                device.findObjects(By.pkg(packageName).clickable(true).hasDescendant(By.text(text))).orEmpty()
            containers.minByOrNull { node ->
                val b = node.visibleBounds
                b.width().toLong() * b.height().toLong()
            } ?: device.findObject(By.pkg(packageName).text(text).clickable(true))
        } catch (_: StaleObjectException) {
            null
        }

    fun waitButtonByText(
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            findButtonByText(text)?.let { return it }
            SystemClock.sleep(POLL_MS)
        }
        val label = waitText(text, CLICK_WAIT_MS)
        return label.parent ?: label
    }

    fun findButtonByDesc(desc: String): UiObject2? =
        try {
            clearAccessibilityCache()
            val containers =
                device.findObjects(By.pkg(packageName).clickable(true).hasDescendant(By.desc(desc))).orEmpty()
            val innermost =
                containers.minByOrNull { node ->
                    val b = node.visibleBounds
                    b.width().toLong() * b.height().toLong()
                }
            innermost
                ?: device.findObject(By.pkg(packageName).desc(desc).clickable(true))
                ?: device.findObject(By.pkg(packageName).desc(desc))?.let { labelled ->
                    labelled.findObject(By.clickable(true)) ?: labelled
                }
        } catch (_: StaleObjectException) {
            null
        }

    fun waitButtonByDesc(
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            findButtonByDesc(desc)?.let { return it }
            SystemClock.sleep(POLL_MS)
        }
        return waitDesc(desc, CLICK_WAIT_MS)
    }

    fun waitGoneText(
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (device.findObject(By.text(text)) == null) return true
            SystemClock.sleep(POLL_MS)
        }
        clearAccessibilityCache()
        return device.findObject(By.text(text)) == null
    }

    fun waitAny(
        vararg texts: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): String {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            for (text in texts) {
                if (device.findObject(By.text(text)) != null) return text
            }
            SystemClock.sleep(POLL_MS)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun waitCondition(
        description: String,
        timeoutMs: Long = TIMEOUT_MS,
        condition: () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (condition()) return
            SystemClock.sleep(POLL_MS)
        }
        clearAccessibilityCache()
        assertTrue("condition never met: $description", condition())
    }

    fun clickText(text: String) {
        val obj = waitText(text)
        val clickable = waitForObject(By.pkg(packageName).clickable(true).hasDescendant(By.text(text)), CLICK_WAIT_MS)
        if (clickable != null) {
            clickable.click()
        } else {
            val bounds = obj.visibleBounds
            device.click(bounds.centerX(), bounds.centerY())
        }
        SystemClock.sleep(SETTLE_MS)
    }

    fun clickDesc(desc: String) {
        waitButtonByDesc(desc).click()
        SystemClock.sleep(SETTLE_MS)
    }

    fun clickDialogAction(
        actionText: String,
        siblingText: String,
    ) {
        val sibling = waitText(siblingText)
        val siblingY = sibling.visibleBounds.centerY()
        val candidates = device.findObjects(By.text(actionText)).orEmpty()
        val target = candidates.minByOrNull { abs(it.visibleBounds.centerY() - siblingY) }
        assertNotNull("dialog action '$actionText' near '$siblingText' not found", target)
        val bounds = target!!.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        SystemClock.sleep(SETTLE_MS)
    }

    fun clickShareForVault(vaultTitle: String) {
        val titleObj = scrollToText(vaultTitle)
        val titleY = titleObj.visibleBounds.centerY()
        val shares = device.findObjects(By.text("Share")).orEmpty()
        val target = shares.minByOrNull { abs(it.visibleBounds.centerY() - titleY) }
        assertNotNull("Share button missing for vault: $vaultTitle", target)
        val bounds = target!!.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        SystemClock.sleep(SETTLE_MS)
    }

    fun fillField(
        index: Int,
        value: String,
    ) {
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT)), TIMEOUT_MS)
        assertNotNull("no edit fields", fields)
        assertTrue("missing field $index of ${fields!!.size}", fields.size > index)
        fields[index].setText(value)
        SystemClock.sleep(INPUT_SETTLE_MS)
    }

    fun fillFieldBelow(
        anchorText: String,
        value: String,
    ) {
        val anchor = scrollToText(anchorText)
        val anchorY = anchor.visibleBounds.centerY()
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT)), TIMEOUT_MS).orEmpty()
        val target =
            fields
                .filter { it.visibleBounds.centerY() >= anchor.visibleBounds.top }
                .minByOrNull { abs(it.visibleBounds.centerY() - anchorY) }
                ?: fields.lastOrNull()
        assertNotNull("no edit field found below '$anchorText'", target)
        target!!.setText(value)
        SystemClock.sleep(INPUT_SETTLE_MS)
    }

    fun findSwitchRow(title: String): UiObject2 {
        scrollToText(title)
        val row = device.wait(Until.findObject(By.checkable(true).hasDescendant(By.text(title))), CLICK_WAIT_MS)
        assertNotNull("switch row missing for: $title", row)
        return row!!
    }

    fun swipeUp() {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 0.55).toInt()
        val endY = (device.displayHeight * 0.22).toInt()
        device.swipe(x, startY, x, endY, 18)
        SystemClock.sleep(SCROLL_SETTLE_MS)
    }

    fun swipeDown() {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 0.28).toInt()
        val endY = (device.displayHeight * 0.72).toInt()
        device.swipe(x, startY, x, endY, 18)
        SystemClock.sleep(SCROLL_SETTLE_MS)
    }

    fun scrollToText(text: String): UiObject2 {
        clearAccessibilityCache()
        device.findObject(By.text(text))?.let { return it }
        repeat(MAX_SCROLLS) {
            swipeUp()
            clearAccessibilityCache()
            device.findObject(By.text(text))?.let { return it }
        }
        repeat(MAX_SCROLLS) {
            swipeDown()
            clearAccessibilityCache()
            device.findObject(By.text(text))?.let { return it }
        }
        return waitText(text, CLICK_WAIT_MS)
    }

    fun scrollToTextContains(text: String): UiObject2 {
        clearAccessibilityCache()
        device.findObject(By.textContains(text))?.let { return it }
        repeat(MAX_SCROLLS) {
            swipeUp()
            clearAccessibilityCache()
            device.findObject(By.textContains(text))?.let { return it }
        }
        repeat(MAX_SCROLLS) {
            swipeDown()
            clearAccessibilityCache()
            device.findObject(By.textContains(text))?.let { return it }
        }
        return waitTextContains(text, CLICK_WAIT_MS)
    }

    fun scrollToDesc(desc: String): UiObject2 {
        clearAccessibilityCache()
        device.findObject(By.pkg(packageName).desc(desc))?.let { return it }
        repeat(MAX_SCROLLS) {
            swipeUp()
            clearAccessibilityCache()
            device.findObject(By.pkg(packageName).desc(desc))?.let { return it }
        }
        repeat(MAX_SCROLLS) {
            swipeDown()
            clearAccessibilityCache()
            device.findObject(By.pkg(packageName).desc(desc))?.let { return it }
        }
        return waitDesc(desc, CLICK_WAIT_MS)
    }

    fun scrollToTop() {
        repeat(4) { swipeDown() }
    }

    @Serializable
    private data class SeededRequest(
        val requesterId: String,
        val name: String = "",
    )

    /**
     * In-memory fake of the personal relay installed through [RelaySync.transportForTest]
     * so instrumentation tests run completely offline and deterministically.
     */
    class InMemoryRelay {
        val channels = linkedMapOf<String, MutableList<String>>()
        val registeredKeys = linkedMapOf<String, String>()

        @Volatile var httpStatus: Int = 200

        @Volatile var transportDown: Boolean = false

        fun install() {
            RelaySync.transportForTest = { path, body -> handle(path, body) }
        }

        fun channel(name: String): List<String> = synchronized(this) { channels[name].orEmpty().toList() }

        private fun ok(body: String) = SimpleResponse(200, "OK", body, emptyMap(), "fake://relay")

        private fun handle(
            path: String,
            bodyJson: String,
        ): SimpleResponse? =
            synchronized(this) {
                if (transportDown) return@synchronized null
                if (httpStatus != 200) {
                    return@synchronized SimpleResponse(httpStatus, "ERR", "", emptyMap(), "fake://relay")
                }
                val body = Json.parseToJsonElement(bodyJson).jsonObject
                when (path) {
                    "/register" -> {
                        registeredKeys[body["id"]!!.jsonPrimitive.content] = body["key"]!!.jsonPrimitive.content
                        ok("{}")
                    }
                    "/getkey" -> {
                        val bundle = registeredKeys[body["id"]?.jsonPrimitive?.content]
                        if (bundle == null) {
                            SimpleResponse(404, "Not Found", "", emptyMap(), "fake://relay")
                        } else {
                            ok(bundle)
                        }
                    }
                    "/append" -> {
                        val channel = body["channel"]!!.jsonPrimitive.content
                        val actions = body["actions"]!!.jsonArray.map { it.jsonPrimitive.content }
                        val log = channels.getOrPut(channel) { mutableListOf() }
                        log += actions
                        ok(buildJsonObject { put("seq", log.size) }.toString())
                    }
                    "/pull" -> {
                        val channel = body["channel"]!!.jsonPrimitive.content
                        val since = body["since"]!!.jsonPrimitive.content.toInt()
                        val log = channels[channel].orEmpty()
                        val slice = log.drop(since.coerceIn(0, log.size))
                        ok(
                            buildJsonObject {
                                put("actions", JsonArray(slice.map { JsonPrimitive(it) }))
                                put("seq", log.size)
                            }.toString(),
                        )
                    }
                    else -> SimpleResponse(404, "Not Found", "", emptyMap(), "fake://relay")
                }
            }
    }

    companion object {
        const val TIMEOUT_MS = 30_000L
        const val GATE_MS = 5_000L
        const val CLICK_WAIT_MS = 3_000L
        const val POLL_MS = 200L
        const val SETTLE_MS = 600L
        const val INPUT_SETTLE_MS = 400L
        const val SCROLL_SETTLE_MS = 350L
        const val MAX_SCROLLS = 10
        const val PERMISSION_GATE = "Grant Required Permissions"
        const val EDIT_TEXT = "android.widget.EditText"

        const val LOCAL_DEVICE_ID = "e2e-local-device"
        const val PEER_DEVICE_ID = "e2e-peer-device"
        const val FIXED_SYNC_EPOCH_MS = 1_781_000_000_000L
        const val FIXED_SNAPSHOT_EPOCH_MS = 1_781_000_000_000L

        val SEEDED_VAULT_KEY_B64: String = Base64.encode(ByteArray(32) { (it * 7 + 13).toByte() })

        private val RELAY_TYPES = listOf("contacts", "calendar", "passwords", "notes", "todos")
        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
