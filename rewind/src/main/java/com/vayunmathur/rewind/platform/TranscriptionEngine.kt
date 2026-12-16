package com.vayunmathur.rewind.platform

/**
 * On-device engine boundary: streaming English ASR (Zipformer en-20M via [NativeStreamingEngine]
 * when available, otherwise [OnDeviceTranscriber]). No Whisper, no cloud.
 */
interface TranscriptionEngine {
    fun start(
        onUtterance: (Long, String, FloatArray?) -> Unit,
        onError: (String) -> Unit,
        onPartial: (String) -> Unit = {},
    )

    fun stop()
}
