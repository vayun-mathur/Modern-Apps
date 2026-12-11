package com.vayunmathur.home.domain

import kotlinx.serialization.Serializable

/** What can set an automation off. Each phone decides this on its own. */
@Serializable
enum class AutomationTrigger {
    ARRIVE_HOME,
    LEAVE_HOME,
}

/** What an automation does when it fires. */
@Serializable
enum class AutomationActionKind {
    /** Send an OnOff/Level command to one Matter device via the hub. */
    MATTER_DEVICE,

    /** Create a task in the Todo app. */
    TODO_TASK,

    /** Post a local notification. Always works; the smoke-test action. */
    NOTIFICATION,
}

/** One user-designated home Wi-Fi network. Several are allowed (mesh + extender). */
@Serializable
data class HomeNetwork(
    /** Network name. May be blank when only the BSSID could be captured at setup. */
    val ssid: String = "",
    /** Access-point MAC captured at setup, or null when it could not be read. */
    val bssid: String? = null,
)

/** One automation: when [trigger] happens, run the [actionKind] action. */
@Serializable
data class AutomationRule(
    val id: String,
    val name: String,
    val trigger: AutomationTrigger,
    val actionKind: AutomationActionKind,
    val enabled: Boolean = true,
    /** Matter target: node id, endpoint, and OnOff command (0=off, 1=on) or level 0..254. */
    val deviceNodeId: Long? = null,
    val deviceEndpoint: Int = 1,
    val deviceName: String = "",
    /** True sends a level; false sends On/Off. */
    val useLevel: Boolean = false,
    val turnOn: Boolean = true,
    val level: Int = 254,
    /** Todo / notification text. */
    val text: String = "",
    /** Minimum gap between two firings of this rule, in milliseconds. */
    val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
) {
    /** Default rule timing constants. */
    companion object {
        const val DEFAULT_COOLDOWN_MS: Long = 5 * 60_000L
    }
}

/** The outcome of one automation firing, shown in the rules list. */
@Serializable
data class AutomationRunResult(
    val ruleId: String,
    val firedAtMs: Long,
    val ok: Boolean,
    val detail: String,
)

/** One Wi-Fi state sample, already stripped of platform types. */
sealed interface WifiObservation {
    /** Connected to a Wi-Fi network. [ssid]/[bssid] are null when Android redacted them. */
    data class Connected(
        val ssid: String?,
        val bssid: String?,
    ) : WifiObservation

    /** Not on any Wi-Fi (Wi-Fi off, or cellular only). */
    data object Disconnected : WifiObservation
}

/** Whether a connected Wi-Fi sample is a designated home network. */
enum class HomeMatch {
    HOME,
    NOT_HOME,

    /** Neither SSID nor BSSID was readable, so home cannot be told apart. */
    UNKNOWN,
}

/** Pure home-network matching: SSID first, BSSID when the SSID is redacted. */
object HomeNetworkMatcher {
    /** The value Android reports when the SSID is redacted for lack of location permission. */
    const val UNKNOWN_SSID: String = "<unknown ssid>"

    /** Strips the quotes [android.net.wifi.WifiInfo] wraps around SSIDs. */
    fun normalizeSsid(raw: String?): String? {
        val trimmed = raw?.trim()?.removeSurrounding("\"")?.trim()
        return trimmed?.takeIf { it.isNotEmpty() && it != UNKNOWN_SSID }
    }

    fun normalizeBssid(raw: String?): String? =
        raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "02:00:00:00:00:00" }

    fun match(
        observation: WifiObservation.Connected,
        homeNetworks: List<HomeNetwork>,
    ): HomeMatch {
        if (homeNetworks.isEmpty()) return HomeMatch.NOT_HOME
        val ssid = normalizeSsid(observation.ssid)
        val bssid = normalizeBssid(observation.bssid)
        if (ssid == null && bssid == null) return HomeMatch.UNKNOWN
        for (home in homeNetworks) {
            val homeSsid = normalizeSsid(home.ssid)
            val homeBssid = normalizeBssid(home.bssid)
            if (bssid != null && homeBssid != null) {
                if (bssid == homeBssid) return HomeMatch.HOME
                continue
            }
            if (ssid != null && homeSsid != null && ssid == homeSsid) return HomeMatch.HOME
        }
        return HomeMatch.NOT_HOME
    }
}
