package com.vayunmathur.globalesim.domain

/**
 * Builds the full SGP.22 activation code (`LPA:1$<smdp>$<matchingId>`) the
 * LPA needs, from the server's [rawCode] + [smdpAddress] pair.
 *
 * The server sometimes returns the code already joined but with the `$`
 * between SM-DP+ host and matching ID missing
 * (`LPA:1$<smdp><matchingId>`), which the LPA rejects straight to manual
 * entry. When the tail starts with our known SM-DP+ address, split there
 * and re-insert the separator instead of passing the fused string through.
 *
 * Returns null when no complete code can be built or when any segment contains
 * whitespace, control characters, or URI query delimiters (`?`, `&`, `#`).
 * Callers gate the install action on a non-null result instead of stranding
 * the user on a manual-entry page.
 */
fun buildActivationCode(
    rawCode: String,
    smdpAddress: String,
): String? {
    val smdp = smdpAddress.trim()
    val body =
        rawCode.trim().let {
            if (it.startsWith("LPA:", ignoreCase = true)) it.substring(4) else it
        }
    val candidate =
        when {
            body.isBlank() -> null
            '$' !in body -> smdp.takeIf { it.isNotBlank() }?.let { "LPA:1\$$it\$$body" }
            else -> buildSegmentedActivationCode(body, smdp)
        }
    return candidate?.takeIf(::isSafeLpaCode)
}

private fun buildSegmentedActivationCode(
    body: String,
    smdp: String,
): String? {
    val parts = body.split('$')
    val tail = parts.last()
    return when {
        parts.size >= 3 && parts[0].trim() == "1" && parts[1].isNotBlank() && parts[2].isNotBlank() ->
            "LPA:$body"
        parts.size < 3 && smdp.isNotEmpty() && tail.startsWith(smdp) && tail.length > smdp.length ->
            "LPA:1\$$smdp\$${tail.substring(smdp.length)}"
        else -> null
    }
}

private fun isSafeLpaCode(code: String): Boolean =
    code.none { it.isWhitespace() || it.isISOControl() || it == '&' || it == '#' || it == '?' }
