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
 * Returns null when no complete code can be built: a profile exists before
 * its activation fields do (both decode to "" when the server omits them),
 * and fabricating `LPA:1$$…` around the blanks hands the installer a string
 * it rejects the same way. Callers gate the install action on a non-null
 * result instead of stranding the user on that manual-entry page.
 */
fun buildActivationCode(rawCode: String, smdpAddress: String): String? {
    val smdp = smdpAddress.trim()
    val body = rawCode.trim().let {
        if (it.startsWith("LPA:", ignoreCase = true)) it.substring(4) else it
    }
    if (body.isBlank()) return null
    if ('$' !in body) {
        if (smdp.isBlank()) return null
        return "LPA:1\$$smdp\$$body"
    }
    val parts = body.split('$')
    if (parts.size >= 3) {
        // Segments are version, SM-DP+ host, matching ID: version must be "1"
        // and both payload segments must be present for the LPA to accept the code.
        if (parts[0].trim() != "1" || parts[1].isBlank() || parts[2].isBlank()) return null
        return "LPA:$body"
    }
    // Fused `<smdp><matchingId>` tail: split at the known SM-DP+ address.
    val tail = parts.last()
    if (smdp.isNotEmpty() &&
        tail.startsWith(smdp) &&
        tail.length > smdp.length
    ) {
        return "LPA:1\$$smdp\$${tail.substring(smdp.length)}"
    }
    return null
}
