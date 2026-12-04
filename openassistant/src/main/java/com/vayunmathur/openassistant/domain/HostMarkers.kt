package com.vayunmathur.openassistant.domain

/**
 * Host markers the ViewModel writes as user turns and [com.vayunmathur.openassistant.util.InferenceService]
 * intercepts: `[HostSendMsg {json}]`, `[HostConfirm id]`, `[HostCancel id]`.
 *
 * Plain string parsing, deliberately no regex. The send marker used to be a
 * companion-object `Regex` in the service, and Android's ICU regex compiler
 * rejected its unescaped closing brace where the JDK compiler is lenient:
 * instantiation of the service — the first thing that happens after the
 * model download gate passes — died with `ExceptionInInitializerError`
 * and the app crashed on every launch (#928). A marker grammar this small
 * needs no pattern engine, so no device regex dialect can take the whole
 * service class down at initialisation again. Host tests cannot reproduce
 * the ICU rejection, which is why the parser itself is pinned here instead.
 */

/** The JSON payload of a `[HostSendMsg {…}]` turn, or null when [text] is not exactly that marker. */
fun hostSendMsgJson(text: String): String? {
    val payload = hostMarkerPayload(text, "HostSendMsg") ?: return null
    return payload.takeIf { it.length >= 2 && it.first() == '{' && it.last() == '}' }
}

/** The pending-call id of a `[HostConfirm id]` turn, or null when [text] is not exactly that marker. */
fun hostConfirmId(text: String): String? = hostMarkerId(text, "HostConfirm")

/** The pending-call id of a `[HostCancel id]` turn, or null when [text] is not exactly that marker. */
fun hostCancelId(text: String): String? = hostMarkerId(text, "HostCancel")

private fun hostMarkerId(text: String, marker: String): String? {
    val payload = hostMarkerPayload(text, marker) ?: return null
    // The old regex captured `[^\]]+`: an id may contain anything but the closing bracket.
    return payload.takeIf { it.isNotEmpty() && ']' !in it }
}

private fun hostMarkerPayload(text: String, marker: String): String? {
    val trimmed = text.trim()
    val prefix = "[$marker "
    if (!trimmed.startsWith(prefix) || !trimmed.endsWith("]")) return null
    return trimmed.substring(prefix.length, trimmed.length - 1)
}
