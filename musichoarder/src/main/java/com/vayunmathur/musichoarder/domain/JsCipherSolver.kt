package com.vayunmathur.musichoarder.domain

import java.net.URLDecoder
import java.net.URLEncoder

/** Parsed WEB player metadata and cached signature decipherer extracted from `base.js`. */
data class CachedPlayerSolver(
    val playerId: String,
    val signatureTimestamp: Int,
    val sigOps: List<SigOp>,
) {
    /** Applies the extracted signature cipher operations to an obfuscated `s` token. */
    fun decipherSignature(input: String): String {
        val chars = input.toCharArray().toMutableList()
        for (op in sigOps) {
            when (op) {
                is SigOp.Reverse -> chars.reverse()
                is SigOp.Splice -> {
                    val drop = op.count.coerceIn(0, chars.size)
                    repeat(drop) { chars.removeAt(0) }
                }
                is SigOp.Swap -> {
                    if (chars.isNotEmpty()) {
                        val idx = op.index % chars.size
                        val tmp = chars[0]
                        chars[0] = chars[idx]
                        chars[idx] = tmp
                    }
                }
            }
        }
        return String(chars.toCharArray())
    }
}

/** Elementary string-permutation operation used by YouTube's `signatureCipher` decoder. */
sealed interface SigOp {
    /** Reverses the character array in place. */
    data object Reverse : SigOp

    /** Drops the first [count] characters. */
    data class Splice(
        val count: Int,
    ) : SigOp

    /** Swaps index 0 with `index % length`. */
    data class Swap(
        val index: Int,
    ) : SigOp
}

/**
 * Pure-Kotlin parser for YouTube's WEB `base.js` player script.
 *
 * Used strictly as a last-resort fallback when `ANDROID_VR`, `IOS`, and `TVHTML5` clients do not
 * return direct pre-signed URLs. Results are cached per `playerId` in memory across the entire
 * bulk queue so `base.js` is never re-fetched per track.
 */
object JsCipherSolver {
    private val PLAYER_ID_REGEX = Regex("""/s/player/([A-Za-z0-9_-]+)/""")
    private val STS_REGEX = Regex("""signatureTimestamp\s*:\s*(\d+)""")
    private val DECIPHER_FN_REGEX =
        Regex("""function\s*\(\w+\)\s*\{\s*\w+=\w+\.split\(""\);([^}]+)return\s+\w+\.join\(""\)""")
    private val CALL_OP_REGEX = Regex("""([A-Za-z0-9_$]+)\.([A-Za-z0-9_$]+)\(\w+,(\d+)\)""")

    /** Extracts the player hash ID from an embed/watch page's `base.js` URL. */
    fun extractPlayerId(baseJsUrl: String): String = PLAYER_ID_REGEX.find(baseJsUrl)?.groupValues?.get(1) ?: "default"

    /** Parses `signatureTimestamp` and signature-deciphering ops out of a `base.js` body. */
    fun parseBaseJs(
        playerId: String,
        jsBody: String,
    ): CachedPlayerSolver {
        val sts =
            STS_REGEX
                .find(jsBody)
                ?.groupValues
                ?.get(1)
                ?.toIntOrNull() ?: FALLBACK_STS
        val ops = extractSigOps(jsBody)
        return CachedPlayerSolver(playerId = playerId, signatureTimestamp = sts, sigOps = ops)
    }

    /**
     * Resolves a `signatureCipher` query string (`s=...&sp=sig&url=...`) into a signed URL
     * using [solver].
     */
    fun resolveSignatureCipher(
        cipherQuery: String,
        solver: CachedPlayerSolver?,
    ): String? {
        val params = parseQueryParams(cipherQuery)
        val rawUrl = params["url"]?.takeIf { it.isNotBlank() } ?: return null
        val s = params["s"]
        if (s.isNullOrBlank()) return rawUrl
        val sp = params["sp"]?.takeIf { it.isNotBlank() } ?: "signature"
        val decodedSig = solver?.decipherSignature(s) ?: s
        val sep = if (rawUrl.contains('?')) '&' else '?'
        return "$rawUrl$sep$sp=${URLEncoder.encode(decodedSig, "UTF-8")}"
    }

    /** Decodes `application/x-www-form-urlencoded` key/value pairs without throwing. */
    fun parseQueryParams(query: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (part in query.split('&')) {
            if (part.isBlank()) continue
            val eq = part.indexOf('=')
            val key = if (eq >= 0) part.substring(0, eq) else part
            val value = if (eq >= 0) part.substring(eq + 1) else ""
            out[decodeUrlComponent(key)] = decodeUrlComponent(value)
        }
        return out
    }

    private fun extractSigOps(jsBody: String): List<SigOp> {
        val fnBody = DECIPHER_FN_REGEX.find(jsBody)?.groupValues?.get(1) ?: return emptyList()
        val calls = CALL_OP_REGEX.findAll(fnBody).toList()
        if (calls.isEmpty()) return emptyList()
        val helperObjName = calls.first().groupValues[1]
        val helperBlock = extractHelperObject(jsBody, helperObjName) ?: return emptyList()
        return calls.mapNotNull { match ->
            val methodName = match.groupValues[2]
            val arg = match.groupValues[3].toIntOrNull() ?: 0
            classifyHelperMethod(helperBlock, methodName, arg)
        }
    }

    private fun extractHelperObject(
        jsBody: String,
        objName: String,
    ): String? {
        val escaped = Regex.escape(objName)
        val startMatch = Regex("""var\s+$escaped\s*=\s*\{""").find(jsBody) ?: return null
        val start = startMatch.range.last
        val end = jsBody.indexOf("};", startIndex = start)
        return if (end > start) jsBody.substring(start, end + 1) else null
    }

    private fun classifyHelperMethod(
        helperBlock: String,
        methodName: String,
        arg: Int,
    ): SigOp? {
        val escaped = Regex.escape(methodName)
        val methodMatch =
            Regex("""$escaped\s*:\s*function\([^)]*\)\s*\{([^}]*)\}""").find(helperBlock)
                ?: return null
        val body = methodMatch.groupValues[1]
        return when {
            body.contains("reverse") -> SigOp.Reverse
            body.contains("splice") -> SigOp.Splice(arg)
            body.contains('%') || body.contains("length") -> SigOp.Swap(arg)
            else -> null
        }
    }

    private fun decodeUrlComponent(raw: String): String =
        runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)

    private const val FALLBACK_STS = 20050
}
