package com.vayunmathur.auto.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.AudioSinkState
import com.vayunmathur.auto.platform.AudioSinkStatus
import com.vayunmathur.auto.protocol.AudioGain
import com.vayunmathur.auto.protocol.AudioSinkRole
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.Text

/**
 * What ch4/5/6 did this session: per-sink bring-up state and arbitrated
 * gain, PCM bytes framed out, mic turns and acks, TTS utterances spoken.
 */
@Composable
fun AudioRow(
    sinkStatus: Map<AudioSinkRole, AudioSinkStatus>,
    bytesSent: Long,
    musicCaptured: Long,
    micTurns: Long,
    micAcks: Long,
    ttsSpoken: Long,
) {
    val sys = sinkStatus[AudioSinkRole.SYSTEM]
    val media = sinkStatus[AudioSinkRole.MEDIA]
    AudioStatRow(stringResource(R.string.session_audio_sys), sys.describe())
    AudioStatRow(stringResource(R.string.session_audio_media), media.describe())
    AudioStatRow(
        stringResource(R.string.session_audio_bytes),
        stringResource(R.string.session_stat_value, bytesSent),
    )
    AudioStatRow(
        stringResource(R.string.session_audio_music_captured),
        stringResource(R.string.session_stat_value, musicCaptured),
    )
    AudioStatRow(
        stringResource(R.string.session_audio_mic),
        pluralStringResource(
            R.plurals.session_audio_mic_value,
            micTurns.coerceIn(0, Int.MAX_VALUE.toLong()).toInt(),
            micTurns,
            micAcks,
        ),
    )
    AudioStatRow(
        stringResource(R.string.session_audio_tts),
        stringResource(R.string.session_stat_value, ttsSpoken),
    )
}

@Composable
private fun AudioStatRow(
    label: String,
    value: String,
) {
    ListItem(
        modifier = Modifier.semantics(mergeDescendants = true) {},
        headlineContent = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(value, maxLines = 2, overflow = TextOverflow.Ellipsis) },
    )
}

@Composable
private fun AudioSinkStatus?.describe(): String =
    when {
        this == null -> stringResource(R.string.session_audio_sink_none)
        state == AudioSinkState.UNSUPPORTED -> stringResource(R.string.session_audio_sink_unsupported)
        state == AudioSinkState.STARTED ->
            stringResource(
                R.string.session_audio_sink_streaming,
                gain.describe(),
            )
        else -> stringResource(R.string.session_audio_sink_idle)
    }

@Composable
private fun AudioGain.describe(): String =
    when (this) {
        AudioGain.FULL -> stringResource(R.string.session_audio_gain_full)
        AudioGain.DUCKED -> stringResource(R.string.session_audio_gain_ducked)
        AudioGain.MUTED -> stringResource(R.string.session_audio_gain_muted)
    }
