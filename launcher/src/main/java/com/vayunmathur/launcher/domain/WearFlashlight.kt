package com.vayunmathur.launcher.domain

/** Our own watch flashlight colour modes; mirrors the stock double-tap behaviour. */
enum class WearFlashlightMode { WHITE, RED }

/** Double-tap toggles white <-> red; single tap never changes mode. */
fun toggleWearFlashlightMode(mode: WearFlashlightMode): WearFlashlightMode = when (mode) {
    WearFlashlightMode.WHITE -> WearFlashlightMode.RED
    WearFlashlightMode.RED -> WearFlashlightMode.WHITE
}

/** Auto-off after this long with no interaction, so the watch is not left lit in a pocket. */
const val WEAR_FLASHLIGHT_TIMEOUT_MS: Long = 120_000L
