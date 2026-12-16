package com.vayunmathur.rewind.platform

import android.content.Context
import com.vayunmathur.library.ml.SpeakerEmbedderHandle
import com.vayunmathur.library.ml.StreamingAsrHandle
import com.vayunmathur.library.ml.VadHandle

/**
 * Engine selection for Rewind: the native Zipformer pipeline when its handles
 * are available (Stage E), otherwise the on-device recognizer stub. Speaker
 * embeddings come from SpeakerEmbedderHandle when available; the caller falls
 * back to turn-based labels via OnlineSpeakerClusterer only when an embedding
 * exists, so unavailable diarization never fakes a speaker.
 */
object RewindEngine {
    fun create(context: Context): TranscriptionEngine {
        val asr = StreamingAsrHandle.create()
        val vad = VadHandle.create()
        val speaker = SpeakerEmbedderHandle.create()
        return if (asr.isAvailable && vad.isAvailable && speaker.isAvailable) {
            NativeStreamingEngine(asr, vad, speaker)
        } else {
            asr.close(); vad.close(); speaker.close()
            OnDeviceTranscriber(context)
        }
    }
}

/** Native pipeline placeholder: chunk loop lands with Stage C/D; until then unavailable handles never select it. */
class NativeStreamingEngine(
    private val asr: StreamingAsrHandle,
    private val vad: VadHandle,
    private val speaker: SpeakerEmbedderHandle,
) : TranscriptionEngine {
    override fun start(onUtterance: (Long, String) -> Unit, onError: (String) -> Unit) {
        if (!asr.isAvailable) { onError("unavailable"); return }
        // Stage E: AudioRecord -> VadHandle -> StreamingAsrHandle -> SpeakerEmbedderHandle.
        onError("unavailable")
    }
    override fun stop() { asr.close(); vad.close(); speaker.close() }
}
