package com.vayunmathur.rewind.platform

/** On-device engine boundary: ultra-efficient, English-first, ideally one model for ASR + speaker ID. No Whisper, no cloud. */
interface TranscriptionEngine {
    fun start(onUtterance: (Long, String) -> Unit, onError: (String) -> Unit)
    fun stop()
}
