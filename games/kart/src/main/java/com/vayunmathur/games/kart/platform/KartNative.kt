// PACKAGE STRUCTURE EXCEPTION (JNI): FQN frozen for native RegisterNatives/symbol mangling
// NOTE: file lives under platform/ but package is ...kart.util to match the native symbol
@file:Suppress("InvalidPackageDeclaration")

package com.vayunmathur.games.kart.util

import com.vayunmathur.games.kart.data.AiDifficulty
import com.vayunmathur.games.kart.data.GameMode
import com.vayunmathur.games.kart.data.ItemRule
import com.vayunmathur.games.kart.data.KartBuild
import com.vayunmathur.games.kart.data.SpeedClass
import com.vayunmathur.games.kart.domain.LanSanitizer
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.log.NativeLoader
import com.vayunmathur.sdk.controller.ControllerContract

/**
 * Sole guarded JNI wrapper for `libkart_engine`.
 *
 * Every call is gated on [isAvailable]; without the `.so` the game runs
 * `domain/PlaceholderRace` cleanly.
 */
@Suppress("TooManyFunctions", "LongParameterList")
object KartNative {
    /** False until `libkart_engine` ships. */
    var isAvailable: Boolean = NativeLoader.load("kart_engine", "KartNative") && initEngine()
        internal set

    // JNI boundary: nativeInit may throw LinkageError or unchecked RuntimeException; all logged here.
    @Suppress("TooGenericExceptionCaught")
    private fun initEngine(): Boolean =
        try {
            nativeInit()
            true
        } catch (failure: LinkageError) {
            logInitFailure(failure)
            false
        } catch (failure: RuntimeException) {
            logInitFailure(failure)
            false
        }

    private fun logInitFailure(failure: Throwable) {
        runCatching {
            Log.error("KartNative", "libkart_engine init failed - running the placeholder race", failure)
        }
    }

    /** Configure course id and speed class for the next [startRace] call. */
    fun configureRace(
        trackId: Int,
        speedClassId: Int,
    ) {
        if (!isAvailable) return
        nativeConfigureRace(trackId.coerceAtLeast(0), speedClassId)
    }

    /** Configure full MK8D race options before [startRace]. */
    fun configureRaceEx(
        trackId: Int,
        speedClass: SpeedClass,
        mode: GameMode,
        aiDifficulty: AiDifficulty,
        itemRule: ItemRule,
        autoAccel: Boolean,
        smartSteer: Boolean,
        build: KartBuild,
    ) {
        if (!isAvailable) return
        nativeConfigureRaceEx(
            trackId = trackId.coerceAtLeast(0),
            speedClass = speedClass.id,
            mode = mode.id,
            aiDifficulty = aiDifficulty.id,
            itemRule = itemRule.id,
            autoAccel = autoAccel,
            smartSteer = smartSteer,
            driverId = build.driverId,
            chassisId = build.chassisId,
            tireId = build.tireId,
            gliderId = build.gliderId,
        )
    }

    /** Start (or restart) the native race. */
    fun startRace(playerIds: List<String>) {
        if (!isAvailable) return
        val safeIds =
            playerIds
                .filter { LanSanitizer.isValidRemoteSeatId(it) }
                .take(ControllerContract.MAX_PLAYERS)
        nativeStartRace(safeIds.joinToString(","))
    }

    /** One player's drive control sample. */
    fun onDriveInput(
        player: Int,
        throttle: Float,
        steering: Float,
        brake: Float,
    ) {
        if (!isAvailable) return
        nativeOnDriveInput(player, throttle, steering, brake)
    }

    fun setDrift(
        player: Int,
        held: Boolean,
    ) {
        if (!isAvailable) return
        nativeSetDrift(player, held)
    }

    fun useItem(player: Int) {
        if (!isAvailable) return
        nativeUseItem(player)
    }

    /** Feed extra MK8D inputs: back-throw, trailing shield hold, look-back camera, jump trick. */
    fun setExtraInput(
        player: Int,
        itemBack: Boolean,
        itemHold: Boolean,
        lookBack: Boolean,
        trick: Boolean,
    ) {
        if (!isAvailable) return
        nativeSetExtraInput(player, itemBack, itemHold, lookBack, trick)
    }

    /** Apply Rocket Start result (`1 = perfect boost`, `2 = stall`, `0 = normal`). */
    fun triggerRocketStart(
        player: Int,
        tier: Int,
    ) {
        if (!isAvailable) return
        nativeTriggerRocketStart(player, tier)
    }

    /** Load serialized Time Trials ghost keyframes before [startRace]. */
    fun loadGhost(ghostData: String) {
        if (!isAvailable) return
        nativeLoadGhost(ghostData)
    }

    /** Export recorded Time Trials ghost keyframes from the live/finished race. */
    fun getGhostData(): String = if (isAvailable) nativeGetGhostData() else ""

    /** Assign (or clear with empty JSON) a custom 3D Yuu avatar for human seat `seat` (`0..3`). */
    fun setSeatYuu(
        seat: Int,
        configJson: String,
    ) {
        if (!isAvailable || seat !in 0 until com.vayunmathur.games.kart.domain.GamepadMapper.MAX_TV_SLOTS) return
        nativeSetSeatYuu(seat, configJson)
    }

    /** Register a bundled glTF 2.0 (`.glb`) vehicle or driver asset in `kart_engine`. */
    fun registerGlbAsset(
        name: String,
        bytes: ByteArray,
    ): Boolean {
        if (!isAvailable || name.isBlank() || bytes.isEmpty()) return false
        return nativeRegisterGlbAsset(name, bytes)
    }

    /** Pause or resume the live native 60 Hz race simulation. */
    fun setPaused(paused: Boolean) {
        if (!isAvailable) return
        nativeSetPaused(paused)
    }

    /** Snapshot for HUD/standings + minimap + SFX events. */
    fun getStandingsJson(): String = if (isAvailable) nativeGetStandingsJson() else "[]"

    /** Surface lifecycle callbacks called by `KartSurfaceView`. */
    fun surfaceCreated(surface: android.view.Surface) {
        if (!isAvailable) return
        nativeSurfaceCreated(surface)
    }

    fun surfaceChanged(
        width: Int,
        height: Int,
    ) {
        if (!isAvailable) return
        nativeSurfaceChanged(width, height)
    }

    fun surfaceDestroyed() {
        if (!isAvailable) return
        nativeSurfaceDestroyed()
    }

    fun onDestroy() {
        if (!isAvailable) return
        nativeOnDestroy()
    }

    private external fun nativeInit(): Boolean

    private external fun nativeConfigureRace(
        trackId: Int,
        speedClass: Int,
    )

    private external fun nativeConfigureRaceEx(
        trackId: Int,
        speedClass: Int,
        mode: Int,
        aiDifficulty: Int,
        itemRule: Int,
        autoAccel: Boolean,
        smartSteer: Boolean,
        driverId: Int,
        chassisId: Int,
        tireId: Int,
        gliderId: Int,
    )

    private external fun nativeStartRace(playerIdsCsv: String)

    private external fun nativeOnDriveInput(
        player: Int,
        throttle: Float,
        steering: Float,
        brake: Float,
    )

    private external fun nativeSetDrift(
        player: Int,
        held: Boolean,
    )

    private external fun nativeUseItem(player: Int)

    private external fun nativeSetExtraInput(
        player: Int,
        itemBack: Boolean,
        itemHold: Boolean,
        lookBack: Boolean,
        trick: Boolean,
    )

    private external fun nativeTriggerRocketStart(
        player: Int,
        tier: Int,
    )

    private external fun nativeLoadGhost(ghostData: String)

    private external fun nativeGetGhostData(): String

    private external fun nativeSetSeatYuu(
        seat: Int,
        configJson: String,
    )

    private external fun nativeRegisterGlbAsset(
        name: String,
        bytes: ByteArray,
    ): Boolean

    private external fun nativeSetPaused(paused: Boolean)

    private external fun nativeGetStandingsJson(): String

    private external fun nativeSurfaceCreated(surface: android.view.Surface)

    private external fun nativeSurfaceChanged(
        width: Int,
        height: Int,
    )

    private external fun nativeSurfaceDestroyed()

    private external fun nativeOnDestroy()
}
