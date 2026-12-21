package com.vayunmathur.camera.platform.still

import android.graphics.Bitmap
import com.vayunmathur.camera.data.SaveTarget
import com.vayunmathur.camera.domain.StillDimensions
import com.vayunmathur.camera.domain.StillFormat
import com.vayunmathur.camera.domain.StillFormatRouting
import com.vayunmathur.camera.domain.still.CapturedStillMeta
import com.vayunmathur.camera.domain.still.PixelOrientation
import com.vayunmathur.camera.domain.still.StillProcessingSpec
import com.vayunmathur.camera.platform.GainMapFrame

/** Input bundle for [StillPipeline.processStill]: raw source JPEG bytes + typed processing spec. */
internal data class StillProcessRequest(
    val sourceJpeg: ByteArray,
    val orientation: PixelOrientation,
    val spec: StillProcessingSpec,
    val meta: CapturedStillMeta,
    val sourceDimensions: StillDimensions? = null,
    val motionMp4: ByteArray? = null,
) {
    override fun equals(other: Any?): Boolean =
        other is StillProcessRequest &&
            orientation == other.orientation &&
            spec == other.spec &&
            meta == other.meta &&
            sourceDimensions == other.sourceDimensions &&
            sourceJpeg.contentEquals(other.sourceJpeg) &&
            (
                motionMp4 == null &&
                    other.motionMp4 == null ||
                    motionMp4 != null &&
                    other.motionMp4 != null &&
                    motionMp4.contentEquals(other.motionMp4)
            )

    override fun hashCode(): Int {
        var result = sourceJpeg.contentHashCode()
        result = 31 * result + orientation.hashCode()
        result = 31 * result + spec.hashCode()
        result = 31 * result + meta.hashCode()
        result = 31 * result + (sourceDimensions?.hashCode() ?: 0)
        result = 31 * result + (motionMp4?.contentHashCode() ?: 0)
        return result
    }
}

/** Input bundle for [StillPipeline.processBitmap]: caller-owned bitmap + orientation + metadata. */
internal data class StillBitmapProcessRequest(
    val bitmap: Bitmap,
    val orientation: PixelOrientation,
    val format: StillFormat,
    val meta: CapturedStillMeta,
    val sourceJpeg: ByteArray? = null,
    val gainMap: GainMapFrame? = null,
    val motionMp4: ByteArray? = null,
)

/** One fully processed, EXIF-stamped (and optionally motion-muxed) still payload ready to save. */
internal data class ProcessedStill(
    val bytes: ByteArray,
    val format: StillFormat,
    val dimensions: StillDimensions?,
    val orientationBaked: Boolean,
) {
    val mimeType: String get() = StillFormatRouting.mimeType(format)
    val extension: String get() = StillFormatRouting.extension(format)

    override fun equals(other: Any?): Boolean =
        other is ProcessedStill &&
            format == other.format &&
            dimensions == other.dimensions &&
            orientationBaked == other.orientationBaked &&
            bytes.contentEquals(other.bytes)

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + format.hashCode()
        result = 31 * result + (dimensions?.hashCode() ?: 0)
        result = 31 * result + orientationBaked.hashCode()
        return result
    }
}

/** Input bundle for [StillPipeline.saveStill]: encoded payload + target + capture metadata. */
internal data class StillSaveRequest(
    val displayName: String,
    val bytes: ByteArray,
    val mimeType: String,
    val target: SaveTarget,
    val timestampMs: Long,
    val dimensions: StillDimensions? = null,
) {
    override fun equals(other: Any?): Boolean =
        other is StillSaveRequest &&
            displayName == other.displayName &&
            mimeType == other.mimeType &&
            target == other.target &&
            timestampMs == other.timestampMs &&
            dimensions == other.dimensions &&
            bytes.contentEquals(other.bytes)

    override fun hashCode(): Int {
        var result = displayName.hashCode()
        result = 31 * result + bytes.contentHashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + target.hashCode()
        result = 31 * result + timestampMs.hashCode()
        result = 31 * result + (dimensions?.hashCode() ?: 0)
        return result
    }
}
