package com.vayunmathur.home.platform

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
import com.vayunmathur.home.domain.DeviceBackend
import com.vayunmathur.home.domain.HubDeviceState
import com.vayunmathur.home.domain.LevelScale
import com.vayunmathur.home.domain.MatterController
import com.vayunmathur.home.domain.TvVolumePolicy
import com.vayunmathur.home.domain.TvVolumeStrategy
import com.vayunmathur.home.domain.parseLevel
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.LevelCommand
import com.vayunmathur.home.protocol.OnOffCommand
import kotlinx.coroutines.delay
import java.lang.reflect.Method

/**
 * The hub TV's own endpoint, and the hub's first real controllable device.
 *
 * - On a variable-volume output, LevelControl maps onto the music stream
 *   volume (level 0..254 scales to the stream's 0..max for the current
 *   output device), so a phone slider audibly moves the TV volume. Setting
 *   a level above zero also unmutes: a muted stream given a level is meant
 *   to be heard. OnOff maps onto mute via ADJUST_MUTE/ADJUST_UNMUTE: off
 *   mutes, on unmutes back to the untouched stream volume. A TV cannot
 *   power itself off from an app, so standby is not claimed; mute is the
 *   honest on/off this hardware offers.
 * - On a fixed-volume output (the box outputs fixed line-level over HDMI
 *   and volume lives on the downstream TV/amp; see [isVolumeFixed]), setting
 *   the stream volume is a no-op by design, so Level/OnOff instead send a
 *   bounded number of volume key events toward HDMI-CEC system audio
 *   (policy: domain/TvVolumePolicy). The HDMI-CEC client classes
 *   (`android.hardware.hdmi.HdmiControlManager`/`HdmiPlaybackClient`) are
 *   system-only: none of them, nor a `hdmi_control` service constant, is in
 *   the public SDK (checked against the API 37 `android.jar`, which has no
 *   `android.hardware.hdmi` classes at all), so a normal app cannot compile
 *   against or rely on them. A reflective probe for a playback client is
 *   kept as a guarded best-effort first transport; the transport that is
 *   public API is [AudioManager.dispatchMediaKeyEvent], which routes a
 *   volume key through the system exactly like a remote-control press (the
 *   path the framework forwards over CEC in system-audio mode). CEC gives
 *   no volume read-back to apps either way.
 *
 * Actuation needs MODIFY_AUDIO_SETTINGS (declared in the manifest): without
 * it AudioManager silently ignores volume changes. Whatever the strategy,
 * the hub reads the actual level/mute back after every command (see
 * HubController) and persists/broadcasts that instead of the requested
 * value, so on a fixed-volume TV whose stream (and therefore read-back)
 * never moves — and whose downstream volume cannot be read back — screens
 * show the stream's real level, never a level the box did not take. The
 * same read-back mismatch that leaves a set or a mute unapplied also
 * marks the output fixed for later commands (and, for a mute, sends one
 * CEC mute key in the same command), for devices whose [AudioManager
 * .isVolumeFixed] does not say so.
 *
 * HUB_STATE devices change no hardware: the controller accepts the command
 * and the hub keeps (and broadcasts) the new state, which the TV UI shows.
 * A CHIP Matter controller belongs behind the same interface once the
 * native SDK is available; see home/AGENTS.md.
 */
class TvEndpointController(
    context: Context,
) : MatterController {
    private val appContext = context.applicationContext
    private val audio = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    /** Set when a stream set is read back unapplied: this output is fixed. */
    @Volatile private var observedFixedVolume: Boolean = false

    private var hdmiProbed: Boolean = false
    private var hdmiPlaybackClient: Any? = null
    private var hdmiSendKeyEvent: Method? = null

    /** Current TV volume as a Matter level, for seeding hub state. */
    fun currentLevel(): Int {
        val manager = audio ?: return 0
        return LevelScale.streamToMatter(
            manager.getStreamVolume(AudioManager.STREAM_MUSIC),
            manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
        )
    }

    /** Current mute state as an on/off value, for seeding hub state. */
    fun isMuted(): Boolean = audio?.isStreamMute(AudioManager.STREAM_MUSIC) ?: false

    override suspend fun applyCommand(
        device: HubDeviceState,
        endpointId: Int,
        clusterId: Int,
        commandId: Int,
        args: Map<String, String>,
    ): Boolean {
        if (device.backend != DeviceBackend.TV_SELF) return true
        val manager = audio ?: return false
        return when (clusterId) {
            ClusterId.LEVEL_CONTROL -> applyLevel(manager, commandId, args)
            ClusterId.ON_OFF -> applyOnOff(manager, commandId)
            else -> false
        }
    }

    private suspend fun applyLevel(
        manager: AudioManager,
        commandId: Int,
        args: Map<String, String>,
    ): Boolean {
        if (commandId != LevelCommand.MOVE_TO_LEVEL) return false
        val level = args[LevelCommand.ARG_LEVEL]?.let { parseLevel(it) } ?: return false
        val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max <= 0) return false
        val target = LevelScale.matterToStream(level, max)
        when (strategy(manager)) {
            TvVolumeStrategy.STREAM_VOLUME -> {
                if (target > 0 && manager.isStreamMute(AudioManager.STREAM_MUSIC)) {
                    manager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
                }
                manager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                if (manager.getStreamVolume(AudioManager.STREAM_MUSIC) != target) {
                    // The set did not take: this output is fixed even though
                    // isVolumeFixed did not say so. Remember it and step the
                    // downstream volume instead of claiming the level.
                    observedFixedVolume = true
                    sendCecLevelSteps(manager, level)
                }
            }
            TvVolumeStrategy.CEC_STEPS -> {
                if (target > 0 && manager.isStreamMute(AudioManager.STREAM_MUSIC)) {
                    sendVolumeKey(manager, KeyEvent.KEYCODE_VOLUME_MUTE)
                }
                sendCecLevelSteps(manager, level)
            }
            TvVolumeStrategy.READBACK_ONLY -> Unit
        }
        return true
    }

    private suspend fun applyOnOff(
        manager: AudioManager,
        commandId: Int,
    ): Boolean {
        val on =
            when (commandId) {
                OnOffCommand.ON -> true
                OnOffCommand.OFF -> false
                // Toggle flips the mute flag: muted turns on, sounding turns off.
                OnOffCommand.TOGGLE -> manager.isStreamMute(AudioManager.STREAM_MUSIC)
                else -> return false
            }
        when (strategy(manager)) {
            TvVolumeStrategy.STREAM_VOLUME -> {
                manager.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    if (on) AudioManager.ADJUST_UNMUTE else AudioManager.ADJUST_MUTE,
                    0,
                )
                // Symmetric with applyLevel's unapplied-set detection: a
                // mute that does not read back marks this output fixed and
                // falls back to one CEC mute key in the same command, so an
                // effectively-fixed HDMI output gets the downstream toggle
                // instead of only an honest-but-inert read-back.
                if (TvVolumePolicy.shouldFallbackToCecMute(on, manager.isStreamMute(AudioManager.STREAM_MUSIC))) {
                    observedFixedVolume = true
                    sendVolumeKey(manager, KeyEvent.KEYCODE_VOLUME_MUTE)
                }
            }
            TvVolumeStrategy.CEC_STEPS -> {
                // One mute key toggles downstream mute; send it only when it
                // moves the known mute state toward the request.
                if (TvVolumePolicy.shouldSendCecMute(on, manager.isStreamMute(AudioManager.STREAM_MUSIC))) {
                    sendVolumeKey(manager, KeyEvent.KEYCODE_VOLUME_MUTE)
                }
            }
            TvVolumeStrategy.READBACK_ONLY -> Unit
        }
        return true
    }

    private fun strategy(manager: AudioManager): TvVolumeStrategy =
        TvVolumePolicy.strategy(
            isVolumeFixed = isVolumeFixed(manager),
            // dispatchMediaKeyEvent is public SDK API, so a volume-key
            // transport exists wherever there is an AudioManager; the
            // reflective HDMI probe below is tried first per key and its
            // failure falls back to that public dispatch. Where a future
            // transport could be absent, this is the fact to change.
            cecAvailable = true,
        )

    private fun isVolumeFixed(manager: AudioManager): Boolean {
        if (observedFixedVolume) return true
        // Public since API 21 (the module's minSdk is 31); a fixed-volume
        // device keeps its stream at one index and ignores volume sets.
        return runCatching { manager.isVolumeFixed() }.getOrDefault(false)
    }

    /** Sends the bounded CEC steps for a move from the read-back level. */
    private suspend fun sendCecLevelSteps(
        manager: AudioManager,
        requestedLevel: Int,
    ) {
        val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val steps = TvVolumePolicy.cecSteps(currentLevel(), requestedLevel, max)
        if (steps == 0) return
        val keyCode = if (steps > 0) KeyEvent.KEYCODE_VOLUME_UP else KeyEvent.KEYCODE_VOLUME_DOWN
        repeat(kotlin.math.abs(steps)) { index ->
            if (index > 0) delay(CEC_STEP_DELAY_MS)
            sendVolumeKey(manager, keyCode)
        }
    }

    /**
     * One volume key press toward CEC system audio. Tries the system-only
     * HDMI playback client first when the guarded probe found one, then the
     * public media-key dispatch. Returns false when neither transport took
     * the key; the caller still succeeds, because the hub read-back — not
     * this attempt — is what screens report.
     */
    private fun sendVolumeKey(
        manager: AudioManager,
        keyCode: Int,
    ): Boolean {
        if (sendHdmiKeyEvent(keyCode)) return true
        return runCatching {
            val now = SystemClock.uptimeMillis()
            manager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            manager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
            true
        }.getOrDefault(false)
    }

    private fun sendHdmiKeyEvent(keyCode: Int): Boolean {
        val client = playbackClient() ?: return false
        val method = hdmiSendKeyEvent ?: return false
        return runCatching {
            method.invoke(client, keyCode, true)
            method.invoke(client, keyCode, false)
            true
        }.getOrDefault(false)
    }

    /**
     * Best-effort probe for the system-only HDMI playback client. Every
     * failure mode (no `hdmi_control` service, not a playback device, the
     * service or method being hidden from normal apps, a security refusal)
     * yields null and the public dispatch transport is used instead.
     */
    private fun playbackClient(): Any? {
        if (hdmiProbed) return hdmiPlaybackClient
        hdmiProbed = true
        val client =
            runCatching {
                val service = appContext.getSystemService(HDMI_CONTROL_SERVICE) ?: return@runCatching null
                val getPlaybackClient = service.javaClass.getMethod("getPlaybackClient")
                getPlaybackClient.invoke(service)
            }.getOrNull()
        hdmiPlaybackClient = client
        hdmiSendKeyEvent =
            client?.javaClass?.methods?.firstOrNull { method ->
                method.name == "sendKeyEvent" &&
                    method.parameterTypes.contentEquals(
                        arrayOf(Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType),
                    )
            }
        if (hdmiSendKeyEvent == null) hdmiPlaybackClient = null
        return hdmiPlaybackClient
    }

    private companion object {
        // Context has no public constant for this system service; the name
        // is used only by the guarded reflective probe above.
        const val HDMI_CONTROL_SERVICE: String = "hdmi_control"

        /** Pause between CEC steps; the bus drops presses sent faster. */
        const val CEC_STEP_DELAY_MS: Long = 40L
    }
}
