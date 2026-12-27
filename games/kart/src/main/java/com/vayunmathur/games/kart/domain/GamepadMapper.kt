package com.vayunmathur.games.kart.domain

import com.vayunmathur.sdk.controller.AXIS_BRAKE
import com.vayunmathur.sdk.controller.AXIS_LEFT_X
import com.vayunmathur.sdk.controller.AXIS_LEFT_Y
import com.vayunmathur.sdk.controller.AXIS_THROTTLE
import com.vayunmathur.sdk.controller.ControllerButton
import com.vayunmathur.sdk.controller.ControllerInput
import com.vayunmathur.sdk.controller.PlayerSlot

private const val DPAD_STEER_MAGNITUDE = 0.6f
private const val DRIFT_TRIGGER_THRESHOLD = 0.35f

/**
 * Pure hardware gamepad mapping & dynamic 1–4 player TV slot table.
 *
 * Maps Bluetooth / USB / Android TV controllers (`SOURCE_GAMEPAD`, `SOURCE_JOYSTICK`,
 * `SOURCE_DPAD`) onto [KartControl] with console-standard bindings:
 * - D-pad / left stick: steering
 * - `A` / `R2`: accelerate
 * - `B` / `L2`: brake & drift
 * - `X` / `L1`: use item
 * - `Y` / `R1`: rear-view look-back
 * - `Start`: pause
 */
object GamepadMapper {
    /** Maximum simultaneous split-screen players on TV (2×2 grid). */
    const val MAX_TV_SLOTS = 4

    /** Android `InputDevice.SOURCE_DPAD` bitmask constant (pure JVM copy). */
    const val SOURCE_DPAD = 0x00000201

    /** Android `InputDevice.SOURCE_GAMEPAD` bitmask constant (pure JVM copy). */
    const val SOURCE_GAMEPAD = 0x00000401

    /** Android `InputDevice.SOURCE_JOYSTICK` bitmask constant (pure JVM copy). */
    const val SOURCE_JOYSTICK = 0x01000010

    /** Android `KeyEvent.KEYCODE_DPAD_CENTER` constant (pure JVM copy). */
    const val KEYCODE_DPAD_CENTER = 23

    /** Android `KeyEvent.KEYCODE_BUTTON_A` constant (pure JVM copy). */
    const val KEYCODE_BUTTON_A = 96

    /** Android `KeyEvent.KEYCODE_BUTTON_START` constant (pure JVM copy). */
    const val KEYCODE_BUTTON_START = 108

    /** True when [sources] advertises a hardware gamepad, joystick, or D-pad controller. */
    fun isControllerSource(sources: Int): Boolean =
        (sources and SOURCE_GAMEPAD) == SOURCE_GAMEPAD ||
            (sources and SOURCE_JOYSTICK) == SOURCE_JOYSTICK ||
            (sources and SOURCE_DPAD) == SOURCE_DPAD

    /** True when [keyCode] is `A`, `Start`, or `Center`, claiming the next open P1–P4 slot. */
    fun isSlotClaimKey(keyCode: Int): Boolean =
        keyCode == KEYCODE_BUTTON_A ||
            keyCode == KEYCODE_BUTTON_START ||
            keyCode == KEYCODE_DPAD_CENTER

    /** Seat id prefix for local hardware controllers routed through [mapHardwareInput]. */
    fun hardwarePlayerId(deviceId: Int): String = "pad-$deviceId"

    /** True when [playerId] belongs to a physical hardware gamepad (`pad-<deviceId>`). */
    fun isHardwarePlayerId(playerId: String): Boolean = playerId.startsWith("pad-")

    /** Map one physical gamepad [ControllerInput] sample onto console-standard [KartControl]. */
    fun mapHardwareInput(input: ControllerInput): KartControl {
        val axes = input.axes
        val stickX = axes.getOrElse(AXIS_LEFT_X) { 0f }
        val stickY = axes.getOrElse(AXIS_LEFT_Y) { 0f }
        val r2Axis = axes.getOrElse(AXIS_THROTTLE) { 0f }.finiteUnit()
        val l2Axis = axes.getOrElse(AXIS_BRAKE) { 0f }.finiteUnit()

        var steering = GameInputLoop.curve(stickX)
        if (steering == 0f) {
            if (input.isPressed(ControllerButton.DPAD_LEFT) || input.hatX < 0) steering = -DPAD_STEER_MAGNITUDE
            if (input.isPressed(ControllerButton.DPAD_RIGHT) || input.hatX > 0) steering = DPAD_STEER_MAGNITUDE
        }

        val gasButton =
            input.isPressed(ControllerButton.A) || input.isPressed(ControllerButton.RIGHT_TRIGGER)
        val brakeButton =
            input.isPressed(ControllerButton.B) || input.isPressed(ControllerButton.LEFT_TRIGGER)
        val throttle =
            maxOf(
                if (gasButton) 1f else 0f,
                GameInputLoop.curve(r2Axis),
                GameInputLoop.curve(-stickY),
            ).coerceIn(0f, 1f)
        val brake =
            maxOf(
                if (brakeButton) 1f else 0f,
                GameInputLoop.curve(l2Axis),
                GameInputLoop.curve(stickY),
            ).coerceIn(0f, 1f)
        val drift = brakeButton || l2Axis >= DRIFT_TRIGGER_THRESHOLD
        val itemUse =
            input.isPressed(ControllerButton.X) || input.isPressed(ControllerButton.LEFT_SHOULDER)
        val lookBack =
            input.isPressed(ControllerButton.Y) || input.isPressed(ControllerButton.RIGHT_SHOULDER)
        val pause = input.isPressed(ControllerButton.START)

        return KartControl(
            throttle = throttle,
            steering = steering.coerceIn(-1f, 1f),
            brake = brake,
            drift = drift,
            itemUse = itemUse,
            itemBack = itemUse && stickY > DRIFT_TRIGGER_THRESHOLD,
            itemHold = input.isPressed(ControllerButton.LEFT_SHOULDER),
            lookBack = lookBack,
            trick = drift,
            pause = pause,
        )
    }

    /** Route either a hardware gamepad seat (`pad-*`) or a phone/touch seat to [KartControl]. */
    fun toKartControl(input: ControllerInput): KartControl =
        if (isHardwarePlayerId(input.playerId)) {
            mapHardwareInput(input)
        } else {
            GameInputLoop.normalize(input)
        }

    /** Build a fixed 4-slot P1–P4 view unifying hardware gamepads and `:games:hub` phones. */
    fun buildTvSlots(
        lobbySlots: List<PlayerSlot>,
        maxSlots: Int = MAX_TV_SLOTS,
    ): List<TvLobbySlot> {
        val active = lobbySlots.distinctBy { it.playerId }.take(maxSlots)
        return List(maxSlots) { index ->
            val slot = active.getOrNull(index)
            if (slot == null) {
                TvLobbySlot(
                    slotIndex = index,
                    kind = TvSlotKind.OPEN,
                    playerId = null,
                    displayName = "",
                    avatarConfigJson = null,
                )
            } else {
                TvLobbySlot(
                    slotIndex = index,
                    kind = if (slot.remote) TvSlotKind.PHONE else TvSlotKind.CONTROLLER,
                    playerId = slot.playerId,
                    displayName = slot.displayName,
                    avatarConfigJson = slot.avatarConfigJson,
                )
            }
        }
    }

    private fun Float.finiteUnit(): Float = if (isFinite()) coerceIn(0f, 1f) else 0f
}

/** Input source kind occupying one TV lobby slot (`P1`–`P4`). */
enum class TvSlotKind {
    OPEN,
    CONTROLLER,
    PHONE,
}

/** One entry in the 4-player TV lobby roster (`slotIndex` in `0..3`). */
data class TvLobbySlot(
    val slotIndex: Int,
    val kind: TvSlotKind,
    val playerId: String?,
    val displayName: String,
    val avatarConfigJson: String?,
)

/**
 * Pure dynamic P1–P4 slot assigner for mixed hardware gamepads (`deviceId`) and phones.
 *
 * Pressing `A` / `Start` / `Center` on any connected controller assigns that `deviceId`
 * to the next open slot (up to [maxSlots]), sharing capacity with remote phones.
 */
class TvSlotAssigner(
    private val maxSlots: Int = GamepadMapper.MAX_TV_SLOTS,
) {
    private val slots: Array<AssignedSlot?> = arrayOfNulls(maxSlots)

    /** One claimed slot entry. */
    data class AssignedSlot(
        val slotIndex: Int,
        val playerId: String,
        val displayName: String,
        val remote: Boolean,
        val deviceId: Int? = null,
    )

    /** Assign hardware [deviceId] to the next open slot; returns slot index `0..3` or null if full. */
    fun claimHardware(
        deviceId: Int,
        displayName: String,
    ): Int? {
        val existing = slots.indexOfFirst { it?.deviceId == deviceId }
        if (existing >= 0) return existing
        val open = slots.indexOfFirst { it == null }
        if (open < 0) return null
        slots[open] =
            AssignedSlot(
                slotIndex = open,
                playerId = GamepadMapper.hardwarePlayerId(deviceId),
                displayName = displayName,
                remote = false,
                deviceId = deviceId,
            )
        return open
    }

    /** Release the slot owned by hardware [deviceId], if any. */
    fun releaseHardware(deviceId: Int): Boolean {
        val idx = slots.indexOfFirst { it?.deviceId == deviceId }
        if (idx < 0) return false
        slots[idx] = null
        return true
    }

    /** Assign a remote phone [playerId] to the next open slot; returns slot index `0..3` or null if full. */
    fun claimPhone(
        playerId: String,
        displayName: String,
    ): Int? {
        val existing = slots.indexOfFirst { it?.playerId == playerId }
        if (existing >= 0) return existing
        val open = slots.indexOfFirst { it == null }
        if (open < 0) return null
        slots[open] =
            AssignedSlot(
                slotIndex = open,
                playerId = playerId,
                displayName = displayName,
                remote = true,
            )
        return open
    }

    /** Release the slot owned by remote [playerId], if any. */
    fun releasePhone(playerId: String): Boolean {
        val idx = slots.indexOfFirst { it?.playerId == playerId && it.remote }
        if (idx < 0) return false
        slots[idx] = null
        return true
    }

    /** Current 4-slot snapshot (`null` means open). */
    fun snapshot(): List<AssignedSlot?> = slots.toList()
}
