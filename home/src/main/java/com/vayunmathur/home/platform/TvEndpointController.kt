package com.vayunmathur.home.platform

import android.content.Context
import android.media.AudioManager
import com.vayunmathur.home.domain.DeviceBackend
import com.vayunmathur.home.domain.HubDeviceState
import com.vayunmathur.home.domain.LevelScale
import com.vayunmathur.home.domain.MatterController
import com.vayunmathur.home.domain.parseLevel
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.LevelCommand
import com.vayunmathur.home.protocol.OnOffCommand

/**
 * The hub TV's own endpoint, and the hub's first real controllable device.
 *
 * - LevelControl maps onto the music stream volume (level 0..254 scales to
 *   the stream's 0..max for the current output device), so a phone slider
 *   audibly moves the TV volume. Setting a level above zero also unmutes:
 *   a muted stream given a level is meant to be heard.
 * - OnOff maps onto mute via ADJUST_MUTE/ADJUST_UNMUTE: off mutes, on
 *   unmutes back to the untouched stream volume. A TV cannot power itself
 *   off from an app, so standby is not claimed; mute is the honest on/off
 *   this hardware offers. (Setting the volume to zero instead would move
 *   the level, not the mute flag [AudioManager.isStreamMute] seeds from.)
 *
 * Actuation needs MODIFY_AUDIO_SETTINGS (declared in the manifest): without
 * it AudioManager silently ignores volume changes. The hub reads the actual
 * level/mute back after every command (see HubController), so a device that
 * clamps or fixes its volume is reported truthfully rather than echoed.
 *
 * HUB_STATE devices change no hardware: the controller accepts the command
 * and the hub keeps (and broadcasts) the new state, which the TV UI shows.
 * A CHIP Matter controller belongs behind the same interface once the
 * native SDK is available; see home/AGENTS.md.
 */
class TvEndpointController(
    context: Context,
) : MatterController {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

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

    private fun applyLevel(
        manager: AudioManager,
        commandId: Int,
        args: Map<String, String>,
    ): Boolean {
        if (commandId != LevelCommand.MOVE_TO_LEVEL) return false
        val level = args[LevelCommand.ARG_LEVEL]?.let { parseLevel(it) } ?: return false
        val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max <= 0) return false
        val target = LevelScale.matterToStream(level, max)
        if (target > 0 && manager.isStreamMute(AudioManager.STREAM_MUSIC)) {
            manager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
        }
        manager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        return true
    }

    private fun applyOnOff(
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
        manager.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            if (on) AudioManager.ADJUST_UNMUTE else AudioManager.ADJUST_MUTE,
            0,
        )
        return true
    }
}
