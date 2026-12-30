package org.schabi.newpipe.extractor.services.youtube

import java.util.concurrent.ConcurrentHashMap
import javax.annotation.Nonnull
import javax.annotation.Nullable
import org.schabi.newpipe.extractor.exceptions.ParsingException

/**
 * Local decoder facade and cache for YouTube signature (`sig`) and throttling (`n`) parameters.
 *
 * All decoding runs locally through the registered [YoutubeJavaScriptDecoder] (wired to the
 * pure-Rust `youpipe_extractor` JS engine on Android). Results are cached per
 * `(playerId, paramType, value)`.
 */
object YoutubeApiDecoder {

    @JvmStatic
    @Nonnull
    private val DECODE_CACHE: MutableMap<String, String> = ConcurrentHashMap()

    @Nullable
    @Volatile
    private var localDecoder: YoutubeJavaScriptDecoder? = null

    @JvmStatic
    @Nonnull
    @Throws(ParsingException::class)
    fun decodeSignature(
        @Nonnull playerId: String,
        @Nonnull signature: String
    ): String {
        return decode(playerId, "sig", signature)
    }

    @JvmStatic
    @Nonnull
    @Throws(ParsingException::class)
    fun decodeThrottlingParameter(
        @Nonnull playerId: String,
        @Nonnull nParameter: String
    ): String {
        return decode(playerId, "n", nParameter)
    }

    @JvmStatic
    @Nonnull
    @Throws(ParsingException::class)
    private fun decode(
        @Nonnull playerId: String,
        @Nonnull paramType: String,
        @Nonnull value: String
    ): String {
        val cacheKey = "$playerId:$paramType:$value"
        DECODE_CACHE[cacheKey]?.let { return it }

        val decoder = localDecoder
            ?: throw ParsingException("No local YouTube JS decoder registered")

        try {
            val result = decoder.decodeBatch(
                playerId,
                if ("sig" == paramType) listOf(value) else null,
                if ("n" == paramType) listOf(value) else null
            )
            val decodedValue = if ("sig" == paramType) {
                result.signatures[value]
            } else {
                result.nParameters[value]
            }
            if (decodedValue.isNullOrEmpty()) {
                throw ParsingException("Local decoder returned empty value for: $value")
            }
            DECODE_CACHE[cacheKey] = decodedValue
            return decodedValue
        } catch (e: ParsingException) {
            throw e
        } catch (e: Exception) {
            throw ParsingException("Local YouTube JS decoder failed", e)
        }
    }

    @JvmStatic
    fun clearCache() {
        DECODE_CACHE.clear()
    }

    @JvmStatic
    fun setLocalDecoder(@Nullable decoder: YoutubeJavaScriptDecoder?) {
        localDecoder = decoder
        clearCache()
    }

    @JvmStatic
    @Nullable
    fun getLocalDecoder(): YoutubeJavaScriptDecoder? {
        return localDecoder
    }

    @JvmStatic
    fun getCacheSize(): Int {
        return DECODE_CACHE.size
    }

    /**
     * Batch decode multiple signatures and throttling parameters locally, reusing cached entries
     * and invoking the registered [YoutubeJavaScriptDecoder] only for uncached inputs.
     */
    @JvmStatic
    @Nonnull
    @Throws(ParsingException::class)
    fun decodeBatch(
        @Nonnull playerId: String,
        @Nullable signatureParams: List<String>?,
        @Nullable nParams: List<String>?
    ): BatchDecodeResult {
        val hasSigs = !signatureParams.isNullOrEmpty()
        val hasNs = !nParams.isNullOrEmpty()

        if (!hasSigs && !hasNs) {
            return BatchDecodeResult(HashMap(), HashMap())
        }

        val sigResults: MutableMap<String, String> = HashMap()
        val nResults: MutableMap<String, String> = HashMap()
        val uncachedSigs: MutableList<String> = ArrayList()
        val uncachedNs: MutableList<String> = ArrayList()

        if (hasSigs) {
            for (sig in signatureParams) {
                val cachedResult = DECODE_CACHE["$playerId:sig:$sig"]
                if (cachedResult != null) {
                    sigResults[sig] = cachedResult
                } else if (!uncachedSigs.contains(sig)) {
                    uncachedSigs.add(sig)
                }
            }
        }

        if (hasNs) {
            for (n in nParams) {
                val cachedResult = DECODE_CACHE["$playerId:n:$n"]
                if (cachedResult != null) {
                    nResults[n] = cachedResult
                } else if (!uncachedNs.contains(n)) {
                    uncachedNs.add(n)
                }
            }
        }

        if (uncachedSigs.isEmpty() && uncachedNs.isEmpty()) {
            return BatchDecodeResult(sigResults, nResults)
        }

        val decoder = localDecoder
            ?: throw ParsingException("No local YouTube JS decoder registered")

        try {
            val fresh = decoder.decodeBatch(
                playerId,
                uncachedSigs.ifEmpty { null },
                uncachedNs.ifEmpty { null }
            )

            for (sig in uncachedSigs) {
                val decodedValue = fresh.signatures[sig]
                if (decodedValue.isNullOrEmpty()) {
                    throw ParsingException(
                        "Local decoder returned empty decoded value for signature: $sig"
                    )
                }
                sigResults[sig] = decodedValue
                DECODE_CACHE["$playerId:sig:$sig"] = decodedValue
            }

            for (nParam in uncachedNs) {
                val decodedValue = fresh.nParameters[nParam]
                if (decodedValue.isNullOrEmpty()) {
                    throw ParsingException(
                        "Local decoder returned empty decoded value for n parameter: $nParam"
                    )
                }
                nResults[nParam] = decodedValue
                DECODE_CACHE["$playerId:n:$nParam"] = decodedValue
            }

            return BatchDecodeResult(sigResults, nResults)
        } catch (e: ParsingException) {
            throw e
        } catch (e: Exception) {
            throw ParsingException("Local YouTube JS batch decoder failed", e)
        }
    }

    /**
     * Result class for batch decode operations.
     */
    class BatchDecodeResult(
        @field:Nonnull
        @JvmField
        val signatures: Map<String, String> = emptyMap(),
        @field:Nonnull
        @JvmField
        val nParameters: Map<String, String> = emptyMap()
    ) {
        @Nonnull
        fun getSignatures(): Map<String, String> = signatures

        @Nonnull
        fun getNParameters(): Map<String, String> = nParameters
    }
}
