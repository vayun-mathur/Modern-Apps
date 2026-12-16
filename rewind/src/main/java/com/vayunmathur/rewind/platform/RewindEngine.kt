package com.vayunmathur.rewind.platform

import android.content.Context
import com.vayunmathur.library.ml.SpeakerEmbedderHandle
import com.vayunmathur.library.ml.StreamingAsrHandle
import com.vayunmathur.library.ml.VadHandle

/**
 * Engine selection for Rewind: selects [NativeStreamingEngine] as soon as the bundled Zipformer
 * ASR handle comes up via [StreamingAsrHandle.inAssets], pairing it with [VadHandle.inAssets]
 * (Silero VAD v5) and [SpeakerEmbedderHandle.inAssets] (3D-Speaker ERes2Net) whenever available.
 * Both [VadHandle] and [SpeakerEmbedderHandle] are optional: when unavailable,
 * [NativeStreamingEngine] gates audio with [com.vayunmathur.rewind.domain.EnergyVad] and
 * [com.vayunmathur.rewind.service.CaptureService] falls back to the turn-based
 * [com.vayunmathur.rewind.domain.Diarization] heuristic. Falls back to [OnDeviceTranscriber] only
 * when native ASR itself is unavailable.
 */
object RewindEngine {
    fun create(context: Context): TranscriptionEngine {
        val asr = StreamingAsrHandle.inAssets(context.assets)
        val vad = VadHandle.inAssets(context.assets)
        val speaker = SpeakerEmbedderHandle.inAssets(context.assets)
        return select(
            asr = asr,
            vad = vad,
            speaker = speaker,
            nativeFactory = { activeAsr, activeVad, activeSpeaker ->
                NativeStreamingEngine(context, activeAsr, activeVad, activeSpeaker)
            },
            fallbackFactory = { OnDeviceTranscriber(context) },
        )
    }

    internal fun select(
        asr: StreamingAsrHandle,
        vad: VadHandle,
        speaker: SpeakerEmbedderHandle,
        asrAvailable: Boolean = asr.isAvailable,
        vadAvailable: Boolean = vad.isAvailable,
        speakerAvailable: Boolean = speaker.isAvailable,
        nativeFactory: (StreamingAsrHandle, VadHandle?, SpeakerEmbedderHandle?) -> TranscriptionEngine,
        fallbackFactory: () -> TranscriptionEngine,
    ): TranscriptionEngine {
        if (!asrAvailable) {
            asr.close()
            vad.close()
            speaker.close()
            return fallbackFactory()
        }
        val activeVad =
            if (vadAvailable) {
                vad
            } else {
                vad.close()
                null
            }
        val activeSpeaker =
            if (speakerAvailable) {
                speaker
            } else {
                speaker.close()
                null
            }
        return nativeFactory(asr, activeVad, activeSpeaker)
    }
}
