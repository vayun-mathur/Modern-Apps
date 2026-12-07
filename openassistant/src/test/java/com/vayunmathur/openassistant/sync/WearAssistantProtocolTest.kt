package com.vayunmathur.openassistant.sync

import com.vayunmathur.library.wearlink.openassistant.WearAssistantAnswer
import com.vayunmathur.library.wearlink.openassistant.WearAssistantProtocol
import com.vayunmathur.library.wearlink.openassistant.WearAssistantQuery
import com.vayunmathur.library.wearlink.openassistant.decodeWearAssistantAnswer
import com.vayunmathur.library.wearlink.openassistant.decodeWearAssistantQuery
import com.vayunmathur.library.wearlink.openassistant.encodeWearAssistantAnswer
import com.vayunmathur.library.wearlink.openassistant.encodeWearAssistantQuery
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WearAssistantProtocolTest {
    @Test
    fun queryGoldenJson() {
        val bytes = encodeWearAssistantQuery(WearAssistantQuery(id = "q1", text = "what time is it"))
        assertEquals("""{"id":"q1","text":"what time is it"}""", bytes.decodeToString())
        assertEquals(WearAssistantQuery("q1", "what time is it"), decodeWearAssistantQuery(bytes))
    }

    @Test
    fun answerGoldenJson() {
        val ok = encodeWearAssistantAnswer(WearAssistantAnswer(id = "q1", text = "It is noon."))
        assertEquals("""{"id":"q1","text":"It is noon."}""", ok.decodeToString())
        assertEquals(WearAssistantAnswer("q1", "It is noon."), decodeWearAssistantAnswer(ok))

        val failed = encodeWearAssistantAnswer(WearAssistantAnswer(id = "q1", error = "Inference timed out."))
        assertEquals("""{"id":"q1","error":"Inference timed out."}""", failed.decodeToString())
        assertEquals(WearAssistantAnswer("q1", error = "Inference timed out."), decodeWearAssistantAnswer(failed))
    }

    @Test
    fun malformedAndBlankPayloadsDecodeNull() {
        assertNull(decodeWearAssistantQuery("not json".encodeToByteArray()))
        assertNull(decodeWearAssistantAnswer("{}".encodeToByteArray()))
        // Blank id or blank query text can never be a real query.
        assertNull(decodeWearAssistantQuery("""{"id":"","text":"hi"}""".encodeToByteArray()))
        assertNull(decodeWearAssistantQuery("""{"id":"q1","text":" "}""".encodeToByteArray()))
    }

    @Test
    fun unknownKeysAreIgnoredForForwardCompatibility() {
        val query = decodeWearAssistantQuery("""{"id":"q2","text":"hi","future":true}""".encodeToByteArray())
        assertEquals(WearAssistantQuery("q2", "hi"), query)
        val answer = decodeWearAssistantAnswer("""{"id":"q2","text":"yo","future":1}""".encodeToByteArray())
        assertEquals(WearAssistantAnswer("q2", "yo"), answer)
    }

    @Test
    fun capsAreTheDocumentedWireLimits() {
        assertEquals(2_000, WearAssistantProtocol.MAX_QUERY_CHARS)
        assertEquals(8_000, WearAssistantProtocol.MAX_ANSWER_CHARS)
        assertEquals("/openassistant/query", WearAssistantProtocol.QUERY_PATH)
        assertEquals("/openassistant/answer", WearAssistantProtocol.ANSWER_PATH)
    }
}
