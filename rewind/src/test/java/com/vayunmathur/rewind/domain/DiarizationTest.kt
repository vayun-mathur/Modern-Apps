package com.vayunmathur.rewind.domain
import org.junit.Assert.*
import org.junit.Test
class DiarizationTest{
 @Test fun splitsConversationAfterGapAndAlternatesSpeakers(){ val out=Diarization.assign(listOf(Utterance(0,"hi"),Utterance(1000,"hello"),Utterance(200_000,"next"))); assertEquals(listOf("Speaker 1","Speaker 2","Speaker 1"),out.map{it.speaker}); assertNotEquals(out[0].conversationId,out[2].conversationId) }
 @Test fun journalGroupsByDay(){ val m=Journal.group(listOf(DiarizedSegment(0,"a","Speaker 1","c1"),DiarizedSegment(90_000_000,"b","Speaker 1","c2"))); assertEquals(2,m.size) }
}
