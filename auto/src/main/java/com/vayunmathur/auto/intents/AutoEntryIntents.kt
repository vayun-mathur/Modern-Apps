package com.vayunmathur.auto.intents

import android.content.Intent
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import com.vayunmathur.auto.network.UsbConnector
import com.vayunmathur.auto.platform.CarChimeraService
import com.vayunmathur.auto.platform.CarStartupService
import com.vayunmathur.auto.platform.WirelessStartupReceiver

/**
 * Validated IPC contracts for every exported entry point in `:auto`.
 *
 * Every exported activity, service, and broadcast receiver parses its incoming
 * [Intent] through one of these contracts before acting on any action, URI, or
 * extra. Hosted third-party `CarAppService` launch requests also pass through
 * [CarHostLaunchContract] so untrusted apps cannot escalate into `:auto`'s
 * own components or leak URI permissions.
 */
object AutoEntryIntents {
    /** Validated actions for `MainActivity` (`LAUNCHER` + `USB_ACCESSORY_ATTACHED`). */
    sealed interface MainAction {
        /** Normal launcher open or benign intent with no USB payload. */
        data object Open : MainAction

        /** AOAP head-unit accessory attached. */
        data class UsbAttached(
            val accessory: UsbAccessory,
        ) : MainAction

        /** USB accessory detached. */
        data object UsbDetached : MainAction

        /** Force-start USB bring-up for the last attached accessory. */
        data object UsbForceStart : MainAction
    }

    /** Validates incoming intents for `MainActivity` and `UsbConnector.onAccessoryIntent`. */
    fun parseMainIntent(intent: Intent?): MainAction =
        when (intent?.action) {
            UsbManager.ACTION_USB_ACCESSORY_ATTACHED -> {
                val accessory = extractAccessory(intent)
                if (accessory != null) MainAction.UsbAttached(accessory) else MainAction.Open
            }
            UsbManager.ACTION_USB_ACCESSORY_DETACHED -> MainAction.UsbDetached
            UsbConnector.ACTION_USB_ACCESSORY_FORCE_START -> MainAction.UsbForceStart
            else -> MainAction.Open
        }

    /** Validates incoming intents for `BootReceiver`. */
    fun isValidBootBroadcast(intent: Intent?): Boolean =
        intent?.action == Intent.ACTION_BOOT_COMPLETED ||
            intent?.action == Intent.ACTION_MY_PACKAGE_REPLACED

    /** Validated startup-chain commands for `CarStartupService`. */
    enum class StartupCommand {
        BT_START,
        START_USB_PROJECTION,
        CAR_STARTUP_NOTIFICATION,
    }

    /** Validates incoming actions for `CarStartupService`. */
    fun parseStartupCommand(intent: Intent?): StartupCommand? =
        when (intent?.action) {
            CarStartupService.ACTION_BT_START -> StartupCommand.BT_START
            CarStartupService.ACTION_START_USB_PROJECTION -> StartupCommand.START_USB_PROJECTION
            CarStartupService.ACTION_CAR_STARTUP_NOTIFICATION -> StartupCommand.CAR_STARTUP_NOTIFICATION
            else -> null
        }

    /** Validates incoming actions for `CarChimeraService`. */
    fun isValidChimeraStart(intent: Intent?): Boolean = intent?.action == CarChimeraService.ACTION_START

    /** Validates incoming actions for `WirelessStartupReceiver`. */
    fun isValidWirelessStartupBroadcast(intent: Intent?): Boolean =
        intent?.action == WirelessStartupReceiver.ACTION_WIRELESS_STARTUP

    /** Validated routing decisions for `DeepLinkResolverActivity`. */
    sealed interface DeepLinkRoute {
        /** Forward a validated chain action into `CarStartupService`. */
        data class StartupChain(
            val startupAction: String,
        ) : DeepLinkRoute

        /** Validated `maauto://` browsable link: open the status/pairing listener safely. */
        data class OpenListener(
            val host: String,
        ) : DeepLinkRoute

        /** Unknown, unsupported, or malformed intent: reject cleanly without side effects. */
        data object Rejected : DeepLinkRoute
    }

    /**
     * Validates incoming intents for `DeepLinkResolverActivity`.
     *
     * Explicit chain actions (`START_USB_PROJECTION`, `BT_START`,
     * `WIRELESS_STARTUP`) map to `CarStartupService` actions; `ACTION_VIEW`
     * links must carry the `maauto` scheme and an allowlisted host (`pair`,
     * `status`, `wireless`, `usb`) with no path traversal. Unknown schemes or
     * actions are rejected instead of waking background services.
     */
    fun parseDeepLink(intent: Intent?): DeepLinkRoute {
        if (intent == null) return DeepLinkRoute.Rejected
        return when (intent.action) {
            CarStartupService.ACTION_START_USB_PROJECTION ->
                DeepLinkRoute.StartupChain(CarStartupService.ACTION_START_USB_PROJECTION)
            CarStartupService.ACTION_BT_START,
            WirelessStartupReceiver.ACTION_WIRELESS_STARTUP,
            -> DeepLinkRoute.StartupChain(CarStartupService.ACTION_BT_START)
            Intent.ACTION_VIEW -> parseBrowsableUri(intent.data)
            else -> DeepLinkRoute.Rejected
        }
    }

    private fun parseBrowsableUri(uri: Uri?): DeepLinkRoute {
        if (uri == null) return DeepLinkRoute.Rejected
        if (!uri.scheme.equals(SCHEME_MAAUTO, ignoreCase = true)) return DeepLinkRoute.Rejected
        val host =
            uri.host?.lowercase()?.takeIf { it in ALLOWED_DEEPLINK_HOSTS }
                ?: return DeepLinkRoute.Rejected
        val path = uri.path.orEmpty()
        if (".." in path || path.length > MAX_DEEPLINK_PATH_LEN) return DeepLinkRoute.Rejected
        return DeepLinkRoute.OpenListener(host)
    }

    /**
     * Sanitizes a Bluetooth MAC address passed across IPC or CDM callbacks.
     * Returns canonical uppercase `XX:XX:XX:XX:XX:XX`, or null if malformed.
     */
    fun sanitizeBluetoothAddress(raw: String?): String? {
        val trimmed = raw?.trim()?.uppercase() ?: return null
        return trimmed.takeIf { BT_MAC_REGEX.matches(it) }
    }

    /**
     * Validates and sanitizes an [Intent] supplied by a hosted third-party
     * `CarAppService` via `ICarHost.startCarApp(intent)`.
     *
     * Rejects intents targeting `:auto`'s own package (preventing privilege
     * escalation into internal or `START_PROJECTION_CHAIN`-guarded components),
     * rejects `file://` URIs and `:auto`-owned `content://` authorities, strips
     * URI-permission grant flags, and enforces `FLAG_ACTIVITY_NEW_TASK`.
     */
    fun sanitizeCarHostLaunch(
        intent: Intent?,
        hostPackageName: String,
    ): Intent? {
        if (intent == null) return null
        val targetPkg = intent.component?.packageName ?: intent.`package`
        if (targetPkg != null && targetPkg == hostPackageName) return null
        val data = intent.data
        if (data != null && isForbiddenUri(data, hostPackageName)) return null
        val clip = intent.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                val clipUri = clip.getItemAt(i)?.uri
                if (clipUri != null && isForbiddenUri(clipUri, hostPackageName)) return null
            }
        }
        val clean = Intent(intent)
        clean.removeFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
        )
        clean.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return clean
    }

    private fun isForbiddenUri(
        uri: Uri,
        hostPackageName: String,
    ): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme == SCHEME_FILE) return true
        if (scheme == SCHEME_CONTENT) {
            val authority = uri.authority?.lowercase().orEmpty()
            val hostPrefix = hostPackageName.lowercase()
            if (authority == hostPrefix || authority.startsWith("$hostPrefix.")) return true
        }
        return false
    }

    @Suppress("DEPRECATION")
    internal fun extractAccessory(intent: Intent): UsbAccessory? =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(UsbManager.EXTRA_ACCESSORY, UsbAccessory::class.java)
            } else {
                intent.getParcelableExtra(UsbManager.EXTRA_ACCESSORY)
            }
        }.getOrNull()

    private const val SCHEME_MAAUTO = "maauto"
    private const val SCHEME_FILE = "file"
    private const val SCHEME_CONTENT = "content"
    private const val MAX_DEEPLINK_PATH_LEN = 128

    private val ALLOWED_DEEPLINK_HOSTS = setOf("pair", "status", "wireless", "usb")
    private val BT_MAC_REGEX = Regex("^[0-9A-F]{2}(:[0-9A-F]{2}){5}$")
}
