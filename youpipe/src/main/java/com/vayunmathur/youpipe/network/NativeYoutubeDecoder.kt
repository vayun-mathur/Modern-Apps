package com.vayunmathur.youpipe.network

import com.vayunmathur.youpipe.nativeext.YouPipeNative
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.services.youtube.YoutubeApiDecoder
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptDecoder

/**
 * Local [YoutubeJavaScriptDecoder] backed by the pure-Rust `youpipe_extractor` decoder
 * (`ma_js_engine`).
 *
 * Checks [YouPipeNative.available] lazily at call time so registering this object in
 * [com.vayunmathur.youpipe.YouPipeApplication.onCreate] never eagerly loads `libyoupipe_extractor`
 * during JVM/Robolectric unit tests.
 */
object NativeYoutubeDecoder : YoutubeJavaScriptDecoder {
    private val json =
        Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }

    @Throws(ParsingException::class)
    override fun getPlayerData(videoId: String): YoutubeJavaScriptDecoder.PlayerData {
        if (!YouPipeNative.available) {
            throw ParsingException("Native YouTube JS decoder library is unavailable")
        }
        val data = unwrap<NativePlayerMetadata>(YouPipeNative.decoderPlayerMetadata())
        return YoutubeJavaScriptDecoder.PlayerData(
            data.playerId,
            data.signatureTimestamp.toInt(),
        )
    }

    @Throws(ParsingException::class)
    override fun decodeBatch(
        playerId: String,
        signatures: List<String>?,
        throttlingParameters: List<String>?,
    ): YoutubeApiDecoder.BatchDecodeResult {
        if (!YouPipeNative.available) {
            throw ParsingException("Native YouTube JS decoder library is unavailable")
        }
        val sigsJson = json.encodeToString(signatures.orEmpty())
        val nsJson = json.encodeToString(throttlingParameters.orEmpty())
        val data =
            unwrap<NativeBatchDecodeResult>(
                YouPipeNative.decoderDecodeBatch(playerId, sigsJson, nsJson),
            )
        return YoutubeApiDecoder.BatchDecodeResult(
            signatures = data.signatures,
            nParameters = data.nParameters,
        )
    }

    private inline fun <reified T> unwrap(payload: String): T {
        val envelope =
            try {
                json.decodeFromString<DecoderEnvelope<T>>(payload)
            } catch (e: SerializationException) {
                throw ParsingException("Failed to decode native YouTube decoder response", e)
            } catch (e: IllegalArgumentException) {
                throw ParsingException("Failed to decode native YouTube decoder response", e)
            }
        if (!envelope.ok || envelope.data == null) {
            throw ParsingException(envelope.error ?: "Native YouTube JS decoder failed")
        }
        return envelope.data
    }

    @Serializable
    private data class DecoderEnvelope<T>(
        val ok: Boolean,
        val data: T? = null,
        val error: String? = null,
    )

    @Serializable
    private data class NativePlayerMetadata(
        @SerialName("player_id") val playerId: String,
        @SerialName("signature_timestamp") val signatureTimestamp: Long,
    )

    @Serializable
    private data class NativeBatchDecodeResult(
        val signatures: Map<String, String> = emptyMap(),
        @SerialName("n_parameters") val nParameters: Map<String, String> = emptyMap(),
    )
}
