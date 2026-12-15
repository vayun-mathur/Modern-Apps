package com.vayunmathur.openassistant.domain

/**
 * Pure construction of the opaque sound-model blob stored for the wake
 * word's [java.util.UUID]-keyed KeyphraseSoundModel.
 *
 * The framework treats KeyphraseSoundModel data as a vendor-opaque blob:
 * it is persisted verbatim in the system enrollment database and handed
 * to the SoundTrigger HAL when recognition loads the model. For the
 * generic enrollable DSP slot this app targets, enrollment consists of
 * the user speaking the keyphrase several times; this combines those
 * PCM samples (16 kHz mono PCM16, as recorded by the enrollment screen)
 * into one deterministic blob: a small header followed by each sample
 * length-prefixed in order, so re-enrollment with the same recordings
 * reproduces the same model bytes.
 */
object EnrollmentModelData {
    /** Number of spoken samples one enrollment collects. */
    const val SAMPLE_COUNT: Int = 3

    /** Magic header identifying this blob format ("OAEM" + version 1). */
    private val HEADER = byteArrayOf(0x4F, 0x41, 0x45, 0x4D, 0x01)

    /**
     * Combines [samples] (raw PCM16 bytes, in recording order) into the
     * model blob. Empty samples are kept (they length-prefix as zero) so
     * the sample count the user completed is preserved in the blob.
     */
    fun combine(samples: List<ByteArray>): ByteArray {
        var size = HEADER.size
        for (sample in samples) size += 4 + sample.size
        val out = ByteArray(size)
        HEADER.copyInto(out)
        var offset = HEADER.size
        for (sample in samples) {
            // Big-endian length prefix, then the sample bytes verbatim.
            out[offset] = (sample.size ushr 24).toByte()
            out[offset + 1] = (sample.size ushr 16).toByte()
            out[offset + 2] = (sample.size ushr 8).toByte()
            out[offset + 3] = sample.size.toByte()
            offset += 4
            sample.copyInto(out, offset)
            offset += sample.size
        }
        return out
    }

    /** True when [data] carries this blob format's header. */
    fun isEnrollmentData(data: ByteArray): Boolean =
        data.size >= HEADER.size && HEADER.indices.all { data[it] == HEADER[it] }
}
