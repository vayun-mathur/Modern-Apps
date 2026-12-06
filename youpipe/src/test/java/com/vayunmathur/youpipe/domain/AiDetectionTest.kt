package com.vayunmathur.youpipe.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Deterministic fixtures only: fixed cue timestamps and texts (FixtureDeterminism). */
class AiDetectionTest {

    private fun cue(startMs: Long, text: String, lengthMs: Long = 4_000) =
        TranscriptCue(startMs, startMs + lengthMs, text)

    private fun sponsorCues(): List<TranscriptCue> {
        val cues = mutableListOf<TranscriptCue>()
        var at = 0L
        val content = listOf(
            "today we are looking at how bridges are built",
            "the first step is surveying the river banks",
            "engineers then sink the foundation piers deep",
            "steel cables carry most of the load here",
            "the deck is poured in sections over weeks",
        )
        for (line in content) {
            cues += cue(at, line)
            at += 4_000
        }
        val read = listOf(
            "but first this video is sponsored by nordvpn",
            "use code bridge to get percent off your plan",
            "go to nordvpn dot com slash bridge today",
            "thanks to our sponsor for supporting the channel",
        )
        for (line in read) {
            cues += cue(at, line)
            at += 4_000
        }
        for (line in content) {
            cues += cue(at, line)
            at += 4_000
        }
        return cues
    }

    @Test
    fun `vtt parser reads timed cues and strips tags`() {
        val vtt = """
            WEBVTT

            00:00:01.000 --> 00:00:04.000
            <c>Hello</c> world

            00:00:04.000 --> 00:00:08.500
            second line here
        """.trimIndent()
        val cues = VttParser.parse(vtt)
        assertEquals(2, cues.size)
        assertEquals(1_000L, cues[0].startMs)
        assertEquals(8_500L, cues[1].endMs)
        assertEquals("Hello world", cues[0].text)
    }

    @Test
    fun `vtt parser collapses rolling caption repeats`() {
        val vtt = """
            WEBVTT

            00:00:00.000 --> 00:00:02.000
            hello there

            00:00:02.000 --> 00:00:04.000
            hello there general kenobi
        """.trimIndent()
        val cues = VttParser.parse(vtt)
        assertEquals(listOf("hello there", "general kenobi"), cues.map { it.text })
    }

    @Test
    fun `classifier scores sponsor read far above content`() {
        val sponsorText = "this video is sponsored by nordvpn use code bridge percent off"
        val contentText = "the steel cables carry most of the load across the river"
        assertTrue(
            TinyTextClassifier.probability(AiCategories.SPONSOR, sponsorText) >
                TinyTextClassifier.probability(AiCategories.SPONSOR, contentText),
        )
        assertTrue(TinyTextClassifier.probability(AiCategories.SPONSOR, sponsorText) > 0.55f)
    }

    @Test
    fun `detector finds the sponsor block between content`() {
        val segments = SponsorSegmentDetector.detect(sponsorCues(), 60_000)
        val sponsor = segments.firstOrNull { it.category == AiCategories.SPONSOR }
        assertNotNull("expected a sponsor segment in $segments", sponsor)
        // Sponsor read starts after the five 4s content cues.
        assertTrue(sponsor!!.startMs in 15_000..25_000)
        assertTrue(sponsor.endMs - sponsor.startMs >= SponsorSegmentDetector.MIN_SEGMENT_MS)
    }

    @Test
    fun `detector returns nothing without cues`() {
        assertTrue(SponsorSegmentDetector.detect(emptyList(), 60_000).isEmpty())
    }

    @Test
    fun `merge snaps to cue edges and drops short segments`() {
        val cues = listOf(cue(0, "a"), cue(4_000, "b"), cue(8_000, "c"), cue(12_000, "d"))
        val raw = listOf(
            AiSegment(AiCategories.SPONSOR, 4_100, 7_900, 0.9f),
            AiSegment(AiCategories.SPONSOR, 30_000, 31_000, 0.9f),
        )
        val merged = SponsorSegmentDetector.mergeAndSnap(raw, cues)
        assertEquals(1, merged.size)
        assertEquals(4_000L, merged[0].startMs)
        assertEquals(8_000L, merged[0].endMs)
    }

    @Test
    fun `skip decision honours per category actions`() {
        val segments = listOf(AiSegment(AiCategories.SPONSOR, 10_000, 20_000, 0.9f))
        val skip = SponsorSegmentDetector.actionAt(
            15_000, segments, mapOf(AiCategories.SPONSOR to SegmentAction.SKIP),
        )
        assertEquals(SegmentAction.SKIP, skip?.second)
        val off = SponsorSegmentDetector.actionAt(
            15_000, segments, mapOf(AiCategories.SPONSOR to SegmentAction.OFF),
        )
        assertNull(off)
        assertNull(SponsorSegmentDetector.actionAt(25_000, segments, mapOf(AiCategories.SPONSOR to SegmentAction.SKIP)))
    }

    @Test
    fun `clickbait title scores above plain title`() {
        val bait = "You WON'T BELIEVE what happens next!!! SHOCKING"
        val plain = "How suspension bridges are built"
        assertTrue(ClickbaitAnalyzer.scoreTitle(bait) > ClickbaitAnalyzer.scoreTitle(plain))
        assertTrue(ClickbaitAnalyzer.isLikelyClickbait(bait))
        assertFalse(ClickbaitAnalyzer.isLikelyClickbait(plain))
    }

    @Test
    fun `honest title prefers content chapter over generated text`() {
        val chapters = listOf(0 to "Intro", 30_000 to "How the cables are anchored")
        val segments = listOf(AiSegment(AiCategories.INTRO, 0, 25_000, 0.8f))
        val title = ClickbaitAnalyzer.honestTitle(chapters, emptyList(), segments, 120_000)
        assertEquals("How the cables are anchored", title)
    }

    @Test
    fun `frame pick uses midpoint of longest content range`() {
        val chapters = listOf(0 to "Start", 60_000 to "Middle part", 100_000 to "End part")
        val previews = listOf(0 to "p0", 60_000 to "p60", 100_000 to "p100")
        val segments = listOf(AiSegment(AiCategories.SPONSOR, 0, 50_000, 0.9f))
        val frame = FramePicker.pick(chapters, previews, segments, 120_000)
        assertNotNull(frame)
        // Content is 50s..120s, midpoint ~85s, latest preview at or before is p60.
        assertEquals(84_999L, frame!!.timestampMs)
        assertEquals("p60", frame.previewUrl)
    }

    @Test
    fun `frame pick is null without chapter previews`() {
        val frame = FramePicker.pick(
            listOf(0 to "Start"), listOf(0 to null), emptyList(), 60_000,
        )
        assertNull(frame)
    }

    @Test
    fun `preferred caption track prefers manual english`() {
        val auto = com.vayunmathur.youpipe.ui.SubtitleTrack("u1", "en", "English (auto)", true, "text/vtt")
        val manual = com.vayunmathur.youpipe.ui.SubtitleTrack("u2", "en", "English", false, "text/vtt")
        val picked = com.vayunmathur.youpipe.network.TranscriptFetcher.preferredTrack(listOf(auto, manual))
        assertEquals("u2", picked?.url)
    }
}
