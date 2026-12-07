package com.vayunmathur.home.platform

import android.content.Context
import android.media.AudioManager
import com.vayunmathur.home.domain.DeviceBackend
import com.vayunmathur.home.domain.HubDeviceState
import com.vayunmathur.home.domain.LevelScale
import com.vayunmathur.home.domain.MatterController
import com.vayunmathur.home.domain.parseOnOff
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.LevelCommand

/**
 * The hub TV's own endpoint, and the hub's first real controllable device.
 *
 * - LevelControl maps onto the music stream volume (level 0..254 scales to
 *   the stream's 0..max), so a phone slider audibly moves the TV volume.
 * - OnOff maps onto mute: on unmutes to the remembered level, off mutes.
 *   A TV cannot power itself off from an app, so standby is not claimed;
 *   mute is the honest on/off this hardware offers.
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

    /** Volume remembered across a mute, so unmute restores it. */
    @Volatile
    private var levelBeforeMute: Int = -1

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
            ClusterId.ON_OFF -> applyOnOff(manager, commandId, args)
            else -> false
        }
    }

    private fun applyLevel(
        manager: AudioManager,
        commandId: Int,
        args: Map<String, String>,
    ): Boolean {
        if (commandId != LevelCommand.MOVE_TO_LEVEL) return false
        val level = args[LevelCommand.ARG_LEVEL]?.toIntOrNull() ?: return false
        val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val target = LevelScale.matterToStream(level, max)
        manager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        if (target > 0) levelBeforeMute = target
        return true
    }

    private fun applyOnOff(
        manager: AudioManager,
        commandId: Int,
        args: Map<String, String>,
    ): Boolean {
        val current = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val targetOn =
            when (commandId) {
                com.vayunmathur.home.protocol.OnOffCommand.ON -> true
                com.vayunmathur.home.protocol.OnOffCommand.OFF -> false
                com.vayunmathur.home.protocol.OnOffCommand.TOGGLE ->
                    current == 0 ||
                        manager.isStreamMute(AudioManager.STREAM_MUSIC)
                else -> return false
            }
        // Toggle arrives without a value; ON/OFF may also carry one in state.
        val resolved = args["on"]?.let { parseOnOff(it) } ?: targetOn
        if (resolved) {
            val restore =
                if (levelBeforeMute > 0) {
                    levelBeforeMute
                } else {
                    manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) / 2
                }
            manager.setStreamVolume(AudioManager.STREAM_MUSIC, restore, 0)
        } else {
            if (current > 0) levelBeforeMute = current
            manager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
        }
        return true
    }
}
