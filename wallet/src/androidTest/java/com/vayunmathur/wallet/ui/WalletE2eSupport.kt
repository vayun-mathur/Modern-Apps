package com.vayunmathur.wallet.ui

import android.app.UiAutomation
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneContract
import com.vayunmathur.wallet.MainActivity
import com.vayunmathur.wallet.data.ImportResult
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.data.PkPassFiles
import com.vayunmathur.wallet.data.WalletRepository
import com.vayunmathur.wallet.domain.PassField
import com.vayunmathur.wallet.domain.PkPassParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Shared deterministic helpers and `.pkpass` builders for Wallet instrumentation E2E tests.
 *
 * Uses UiDevice polling rather than compose-test's Espresso idle-sync (which reflects on hidden
 * InputManager APIs absent on current Android releases).
 */
internal object WalletE2eSupport {
    const val TIMEOUT_MS = 20_000L
    const val SHORT_TIMEOUT_MS = 5_000L
    const val POLL_MS = 200L
    const val CLICK_SETTLE_MS = 400L
    const val NANOS_PER_MS = 1_000_000L

    const val PKPASS_MIME = "application/vnd.apple.pkpass"
    const val OCTET_STREAM_MIME = "application/octet-stream"

    const val APP_TITLE = "Wallet"
    const val EMPTY_LIST = "No passes yet. Import a .pkpass file to add one."
    const val PASS_NOT_FOUND = "Pass not found"
    const val EXPIRED_LABEL = "Expired"
    const val TRUST_VERIFIED = "Manifest verified — Apple signature not verified"
    const val TRUST_UNVERIFIED = "Unverified — invalid manifest; Apple signature not verified"
    const val DETAILS_HEADER = "Details"
    const val BACK_FIELDS_HEADER = "Back fields"

    const val KIND_BOARDING = "Boarding passes"
    const val KIND_EVENT = "Event tickets"
    const val KIND_COUPON = "Coupons"
    const val KIND_STORE = "Store cards"
    const val KIND_GENERIC = "Passes"

    const val ADD_DESC = "Add"
    const val BACK_DESC = "Back"
    const val SHARE_DESC = "Share pass"
    const val DELETE_DESC = "Delete pass"

    const val DELETE_TITLE = "Delete pass?"
    const val DELETE_CONFIRM = "Delete"
    const val DELETE_CANCEL = "Cancel"

    const val NO_PICKER = "No file picker available"
    const val SHARE_FAILED = "Could not share pass"
    const val PERMISSION_GATE = "Grant Required Permissions"

    const val ERROR_INVALID_BUNDLE = "That file is not a valid .pkpass bundle."
    const val ERROR_NO_PASS_JSON = "That .pkpass has no readable pass.json."

    // Fixed deterministic dates far in the future / past so active vs expired assertions
    // never drift with the device clock.
    const val FUTURE_RELEVANT_EARLY = "2099-06-15T09:00:00Z"
    const val FUTURE_EXPIRY_EARLY = "2099-06-16T09:00:00Z"
    const val FUTURE_RELEVANT_MID = "2099-07-01T19:30:00Z"
    const val FUTURE_RELEVANT_LATE = "2099-08-01T10:00:00Z"
    const val PAST_RELEVANT = "2020-01-01T08:00:00Z"
    const val PAST_EXPIRY = "2020-01-02T08:00:00Z"

    enum class ManifestMode {
        UNSIGNED,
        VERIFIED,
        TAMPERED,
    }

    data class PassSpec(
        val kindKey: String = "generic",
        val passTypeIdentifier: String = "pass.com.vayunmathur.e2e",
        val serialNumber: String,
        val organizationName: String,
        val description: String,
        val logoText: String = "",
        val backgroundColor: String = "rgb(20, 80, 160)",
        val foregroundColor: String = "rgb(255, 255, 255)",
        val relevantDate: String = "",
        val expirationDate: String = "",
        val primaryFields: List<PassField> = emptyList(),
        val secondaryFields: List<PassField> = emptyList(),
        val auxiliaryFields: List<PassField> = emptyList(),
        val backFields: List<PassField> = emptyList(),
        val barcodeFormat: String? = "PKBarcodeFormatQR",
        val barcodeMessage: String? = null,
        val useBarcodesArray: Boolean = false,
        val manifestMode: ManifestMode = ManifestMode.UNSIGNED,
    )

    fun clearWalletState(context: Context) {
        val repo = WalletRepository.get(context)
        runBlocking {
            repo.getPasses().forEach { pass ->
                repo.deletePass(pass.id)
            }
        }
        val passesDir = File(context.filesDir, "passes")
        if (passesDir.exists()) {
            passesDir.listFiles()?.forEach { file ->
                runCatching { file.deleteRecursively() }
            }
        }
    }

    fun storedPasses(context: Context): List<Pass> = runBlocking { WalletRepository.get(context).getPasses() }

    fun passFile(
        context: Context,
        pass: Pass,
    ): File = PkPassFiles(context, WalletRepository.get(context)).passFile(pass)

    fun seedPass(
        context: Context,
        spec: PassSpec,
    ): Pass {
        val repo = WalletRepository.get(context)
        val files = PkPassFiles(context, repo)
        val result = runBlocking { files.importBytes(buildPkPassZip(spec)) }
        assertTrue("seeding pass failed: $result", result is ImportResult.Success)
        return (result as ImportResult.Success).pass
    }

    fun buildPkPassZip(spec: PassSpec): ByteArray {
        val passJsonBytes = buildPassJson(spec).encodeToByteArray()
        val entries = linkedMapOf<String, ByteArray>("pass.json" to passJsonBytes)
        when (spec.manifestMode) {
            ManifestMode.UNSIGNED -> Unit
            ManifestMode.VERIFIED -> {
                entries["icon.png"] = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
                entries["manifest.json"] = buildManifestJson(entries)
                entries["signature"] = byteArrayOf(0x30, 0x06, 0x02, 0x01, 0x01)
            }
            ManifestMode.TAMPERED -> {
                entries["icon.png"] = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
                entries["manifest.json"] = buildManifestJson(entries)
                entries["icon.png"] = byteArrayOf(0x00, 0x01, 0x02, 0x03)
                entries["signature"] = byteArrayOf(0x30, 0x06, 0x02, 0x01, 0x01)
            }
        }
        return zipEntries(entries)
    }

    fun zipEntries(entries: Map<String, ByteArray>): ByteArray =
        ByteArrayOutputStream()
            .also { sink ->
                ZipOutputStream(sink).use { zip ->
                    entries.forEach { (name, bytes) ->
                        zip.putNextEntry(ZipEntry(name))
                        zip.write(bytes)
                        zip.closeEntry()
                    }
                }
            }.toByteArray()

    fun publishBytesToMediaStore(
        context: Context,
        displayName: String,
        mimeType: String,
        bytes: ByteArray,
        trackedUris: MutableList<Uri>,
    ): Uri {
        val resolver = context.contentResolver
        val values =
            ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "Download")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        assertNotNull("MediaStore Downloads insert failed for $displayName", uri)
        val nonNullUri = requireNotNull(uri)
        trackedUris.add(nonNullUri)
        resolver.openOutputStream(nonNullUri)!!.use { it.write(bytes) }
        val publish = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
        resolver.update(nonNullUri, publish, null, null)
        return nonNullUri
    }

    fun cleanupMediaUris(
        context: Context,
        uris: MutableList<Uri>,
    ) {
        val resolver = context.contentResolver
        uris.forEach { uri ->
            runCatching { resolver.delete(uri, null, null) }
        }
        uris.clear()
    }

    fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info =
            try {
                packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
    }

    fun launchWallet(
        device: UiDevice,
        context: Context,
    ) {
        val pkg = context.packageName
        val intent = context.packageManager.getLaunchIntentForPackage(pkg)
        assertNotNull("no launcher intent for $pkg", intent)
        requireNotNull(intent).addFlags(
            Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK,
        )
        context.startActivity(intent)
        assertNotNull(
            "Wallet top bar never appeared after launch",
            device.wait(Until.findObject(By.text(APP_TITLE)), TIMEOUT_MS),
        )
        assertNull("unexpected permission gate shown", device.findObject(By.text(PERMISSION_GATE)))
    }

    fun startViewImport(
        context: Context,
        uri: Uri,
        mimeType: String = PKPASS_MIME,
        explicitActivity: Boolean = false,
    ) {
        val intent =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType)
                if (explicitActivity) {
                    setClass(context, MainActivity::class.java)
                } else {
                    setPackage(context.packageName)
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        context.startActivity(intent)
    }

    fun startSendImport(
        context: Context,
        uri: Uri,
        mimeType: String = PKPASS_MIME,
    ) {
        val intent =
            Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("pkpass", uri)
                setPackage(context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        context.startActivity(intent)
    }

    fun startOpenOnPhone(
        context: Context,
        passId: String,
        clearTask: Boolean = false,
    ) {
        val intent =
            Intent(context, MainActivity::class.java).apply {
                putExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID, passId)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (clearTask) addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
        context.startActivity(intent)
    }

    fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache() }
        }
    }

    fun pollUntil(
        timeoutMs: Long = TIMEOUT_MS,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.nanoTime() + timeoutMs * NANOS_PER_MS
        while (System.nanoTime() < deadline) {
            clearAccessibilityCache()
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        clearAccessibilityCache()
        return condition()
    }

    fun waitText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        var obj: UiObject2? = null
        pollUntil(timeoutMs) {
            obj = device.findObject(By.text(text))
            obj != null
        }
        assertNotNull("never appeared: '$text'", obj)
        return requireNotNull(obj)
    }

    fun waitDesc(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val selector =
            if (desc == BACK_DESC) {
                By.pkg(InstrumentationRegistry.getInstrumentation().targetContext.packageName).desc(desc)
            } else {
                By.desc(desc)
            }
        var obj: UiObject2? = null
        pollUntil(timeoutMs) {
            obj = device.findObject(selector)
            obj != null
        }
        assertNotNull("contentDescription never appeared: '$desc'", obj)
        return requireNotNull(obj)
    }

    fun clickText(
        device: UiDevice,
        text: String,
    ) {
        val obj = waitText(device, text)
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(CLICK_SETTLE_MS)
    }

    fun clickDesc(
        device: UiDevice,
        desc: String,
    ) {
        val obj = waitDesc(device, desc)
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(CLICK_SETTLE_MS)
    }

    /** Finds [text] on screen, scrolling downward if needed on phone viewports. */
    fun scrollToFindText(
        device: UiDevice,
        text: String,
        maxSwipes: Int = 6,
    ): UiObject2 {
        device.wait(Until.findObject(By.text(text)), SHORT_TIMEOUT_MS)?.let { return it }
        val cx = device.displayWidth / 2
        val startY = (device.displayHeight * 0.78f).toInt()
        val endY = (device.displayHeight * 0.25f).toInt()
        repeat(maxSwipes) {
            device.swipe(cx, startY, cx, endY, 18)
            Thread.sleep(CLICK_SETTLE_MS)
            device.findObject(By.text(text))?.let { return it }
        }
        throw AssertionError("never appeared even after scrolling: '$text'")
    }

    /** Scrolls back up to the top of a vertical scrollable screen. */
    fun scrollToTop(
        device: UiDevice,
        swipes: Int = 5,
    ) {
        val cx = device.displayWidth / 2
        val startY = (device.displayHeight * 0.25f).toInt()
        val endY = (device.displayHeight * 0.80f).toInt()
        repeat(swipes) {
            device.swipe(cx, startY, cx, endY, 14)
        }
        Thread.sleep(CLICK_SETTLE_MS)
    }

    private fun buildManifestJson(entries: Map<String, ByteArray>): ByteArray {
        val pairs =
            entries.entries.joinToString(",") { (name, bytes) ->
                "\"${escapeJson(name)}\":\"${PkPassParser.sha1Hex(bytes)}\""
            }
        return "{$pairs}".encodeToByteArray()
    }

    private fun buildPassJson(spec: PassSpec): String {
        val props = mutableListOf<String>()
        props.add("\"formatVersion\": 1")
        props.add("\"passTypeIdentifier\": \"${escapeJson(spec.passTypeIdentifier)}\"")
        props.add("\"serialNumber\": \"${escapeJson(spec.serialNumber)}\"")
        props.add("\"teamIdentifier\": \"E2ETEAM00\"")
        props.add("\"organizationName\": \"${escapeJson(spec.organizationName)}\"")
        props.add("\"description\": \"${escapeJson(spec.description)}\"")
        if (spec.logoText.isNotEmpty()) {
            props.add("\"logoText\": \"${escapeJson(spec.logoText)}\"")
        }
        if (spec.backgroundColor.isNotEmpty()) {
            props.add("\"backgroundColor\": \"${escapeJson(spec.backgroundColor)}\"")
        }
        if (spec.foregroundColor.isNotEmpty()) {
            props.add("\"foregroundColor\": \"${escapeJson(spec.foregroundColor)}\"")
        }
        if (spec.relevantDate.isNotEmpty()) {
            props.add("\"relevantDate\": \"${escapeJson(spec.relevantDate)}\"")
        }
        if (spec.expirationDate.isNotEmpty()) {
            props.add("\"expirationDate\": \"${escapeJson(spec.expirationDate)}\"")
        }
        val styleJson =
            buildString {
                append("{")
                append("\"primaryFields\": ${fieldsJson(spec.primaryFields)},")
                append("\"secondaryFields\": ${fieldsJson(spec.secondaryFields)},")
                append("\"auxiliaryFields\": ${fieldsJson(spec.auxiliaryFields)},")
                append("\"backFields\": ${fieldsJson(spec.backFields)}")
                append("}")
            }
        props.add("\"${escapeJson(spec.kindKey)}\": $styleJson")
        if (!spec.barcodeFormat.isNullOrBlank() && !spec.barcodeMessage.isNullOrBlank()) {
            val barcodeObj =
                """{"format": "${escapeJson(spec.barcodeFormat)}", """ +
                    """"message": "${escapeJson(spec.barcodeMessage)}", """ +
                    """"messageEncoding": "iso-8859-1"}"""
            if (spec.useBarcodesArray) {
                props.add("\"barcodes\": [$barcodeObj]")
            } else {
                props.add("\"barcode\": $barcodeObj")
            }
        }
        return "{${props.joinToString(",")}}"
    }

    private fun fieldsJson(fields: List<PassField>): String =
        fields.joinToString(prefix = "[", postfix = "]") { field ->
            """{"key": "${escapeJson(field.key)}", """ +
                """"label": "${escapeJson(field.label)}", """ +
                """"value": "${escapeJson(field.value)}"}"""
        }

    private fun escapeJson(value: String): String =
        value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
}
