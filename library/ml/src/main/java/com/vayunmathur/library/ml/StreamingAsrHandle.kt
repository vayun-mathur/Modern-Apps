package com.vayunmathur.library.ml

/**
 * Phase-0 bench handle: ultra-efficient English-first streaming ASR for Rewind.
 * Target: Moonshine v2 Tiny quantized, fallback sherpa-onnx Zipformer 20M INT8.
 * Weights are NOT vendored yet, so [isAvailable] is false and [acceptChunk] emits nothing.
 * Contract: incremental 16 kHz chunks, partial/final text via [Listener]; no 30 s windows.
 */
class StreamingAsrHandle private constructor() : MlHandle({}) {
    interface Listener {
        fun onPartial(text: String)
        fun onFinal(text: String)
    }
    var listener: Listener? = null
    fun acceptChunk(pcm: FloatArray) { /* native streaming graph lands here in Phase 1 */ }
    fun finishUtterance() { listener?.onFinal("") }
    companion object {
        fun create(): StreamingAsrHandle = StreamingAsrHandle()
    }
}
