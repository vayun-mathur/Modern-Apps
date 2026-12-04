package com.vayunmathur.openassistant.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The host markers used to be companion-object regexes in InferenceService.
 * Android's ICU regex compiler rejected one of them where the JDK compiler
 * is lenient, so the service class failed to initialise and the app crashed
 * on every launch after the model download (#928). The parser is plain
 * string code now; these tests pin its grammar, including the exact payload
 * shape from the crash report, which host regex tests could not protect.
 */
class HostMarkersTest {

    @Test
    fun sendMarkerReturnsItsJsonPayload() {
        val payload = """{"address":"+15551234","line":"Sim","body":"running late"}"""
        assertEquals(payload, hostSendMsgJson("[HostSendMsg $payload]"))
    }

    @Test
    fun sendMarkerKeepsBracesAndBracketsInsideThePayload() {
        val payload = """{"body":"meet at } ] o'clock {now}"}"""
        assertEquals(payload, hostSendMsgJson("[HostSendMsg $payload]"))
    }

    @Test
    fun sendMarkerAcceptsWhitespaceAroundTheTurn() {
        assertEquals("""{"a":"b"}""", hostSendMsgJson("  [HostSendMsg {\"a\":\"b\"}]  "))
    }

    @Test
    fun sendMarkerRejectsNonMarkersAndMalformedPayloads() {
        assertNull(hostSendMsgJson("hello"))
        assertNull(hostSendMsgJson("[HostSendMsg {not json]"))
        assertNull(hostSendMsgJson("[HostSendMsg no-braces]"))
        assertNull(hostSendMsgJson("[HostSendMsg {}] trailing"))
        assertNull(hostSendMsgJson("prefix [HostSendMsg {}]"))
        assertNull(hostSendMsgJson("[HostConfirm {}]"))
        assertNull(hostSendMsgJson(""))
    }

    @Test
    fun confirmAndCancelReturnTheirIds() {
        assertEquals("abc-123", hostConfirmId("[HostConfirm abc-123]"))
        assertEquals("abc-123", hostCancelId("[HostCancel abc-123]"))
        assertNull(hostConfirmId("[HostCancel abc-123]"))
        assertNull(hostCancelId("[HostConfirm abc-123]"))
    }

    @Test
    fun confirmAndCancelRejectEmptyBracketedOrTrailingIds() {
        assertNull(hostConfirmId("[HostConfirm ]"))
        assertNull(hostCancelId("[HostCancel a]b]"))
        assertNull(hostConfirmId("[HostConfirm abc] extra"))
        assertNull(hostConfirmId("[HostConfirm abc"))
        assertNull(hostCancelId("HostCancel abc]"))
    }
}
