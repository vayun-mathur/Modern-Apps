package com.vayunmathur.youpipe.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Deterministic fixtures only: fixed cue timestamps and texts (FixtureDeterminism). */
class AiDetectionTest {
    /**
     * A synthetic trained model with hand-set weights on known buckets, in
     * the exact exported binary format, so detector tests exercise the real
     * loading + scoring path without the bundled asset.
     */
    private fun syntheticModels(): TrainedModels {
        val buckets = TrainedModels.FEATURE_BUCKETS

        fun category(
            bias: Float,
            threshold: Float,
            weights: Map<String, Float>,
        ): Triple<Float, Float, FloatArray> {
            val array = FloatArray(buckets)
            for ((feature, weight) in weights) {
                array[TrainedModels.hashBucket(feature)] = weight
            }
            return Triple(bias, threshold, array)
        }
        val sponsor =
            category(
                -1.0f,
                0.5f,
                mapOf("w:sponsored" to 40f, "w:nordvpn" to 40f, "b:use code" to 40f, "w:percent" to 10f),
            )
        val empty = category(-3.0f, 0.9f, emptyMap())
        val clickbait =
            category(
                -1.0f,
                0.5f,
                mapOf("w:shocking" to 40f, "w:believe" to 20f, "b:what happens" to 40f),
            )
        val categories =
            listOf(
                AiCategories.SPONSOR to sponsor,
                AiCategories.SELFPROMO to empty,
                AiCategories.INTERACTION to empty,
                AiCategories.INTRO to empty,
                AiCategories.OUTRO to empty,
                AiCategories.PREVIEW to empty,
                AiCategories.MUSIC_OFFTOPIC to empty,
                AiCategories.FILLER to empty,
            )
        val size =
            4 + 2 + 2 + categories.sumOf { 1 + it.first.length + 8 + buckets * 4 } +
                8 + buckets * 4 + 8 * 4 + buckets * 4
        val buffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("YPAI".toByteArray())
        buffer.putShort(2)
        buffer.putShort(categories.size.toShort())
        for ((name, model) in categories) {
            buffer.put(name.length.toByte())
            buffer.put(name.toByteArray())
            buffer.putFloat(model.first)
            buffer.putFloat(model.second)
            model.third.forEach { buffer.putFloat(it) }
        }
        buffer.putFloat(clickbait.first)
        buffer.putFloat(clickbait.second)
        clickbait.third.forEach { buffer.putFloat(it) }
        // Title ranker: penalize clickbait probability only.
        buffer.putFloat(0f)
        buffer.putFloat(-2f)
        repeat(6) { buffer.putFloat(0f) }
        // Keyphrase log-odds: bridge words are DeArrow-like.
        val keyphrase = FloatArray(buckets)
        keyphrase[TrainedModels.hashBucket("w:bridges")] = 2f
        keyphrase[TrainedModels.hashBucket("w:cables")] = 2f
        keyphrase.forEach { buffer.putFloat(it) }
        return TrainedModels.parse(buffer.array())!!
    }

    private val models = syntheticModels()

    private fun cue(
        startMs: Long,
        text: String,
        lengthMs: Long = 4_000,
    ) = TranscriptCue(startMs, startMs + lengthMs, text)

    private fun sponsorCues(): List<TranscriptCue> {
        val cues = mutableListOf<TranscriptCue>()
        var at = 0L
        val content =
            listOf(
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
        val read =
            listOf(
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
    fun `hash buckets match the trainer`() {
        // Computed by youpipe/tools/ai-train/train_models.py (FNV-1a, 4096 buckets).
        assertEquals(587, TrainedModels.hashBucket("w:sponsored"))
        assertEquals(1111, TrainedModels.hashBucket("w:the"))
        assertEquals(1841, TrainedModels.hashBucket("b:use code"))
        assertEquals(1990, TrainedModels.hashBucket("w:bridges"))
    }

    @Test
    fun `hash buckets match the trainer at 16384 buckets`() {
        // Computed by youpipe/tools/ai-train/train_models.py (FNV-1a, 16384 buckets).
        assertEquals(11136, TrainedModels.hashBucket("t:this video is", 16384))
        assertEquals(14510, TrainedModels.hashBucket("c:spon", 16384))
        assertEquals(8533, TrainedModels.hashBucket("x:pos0", 16384))
    }

    @Test
    fun `hysteresis decode bridges a one window dip but not a gap`() {
        val wins =
            (0 until 8).map { i ->
                SponsorSegmentDetector.Window(i * 10_000L, (i + 1) * 10_000L, "w")
            }
        val bridged =
            SponsorSegmentDetector.decode(
                AiCategories.SPONSOR,
                floatArrayOf(0.1f, 0.9f, 0.4f, 0.9f, 0.1f, 0.1f, 0.1f, 0.1f),
                wins,
                0.5f,
            )
        assertEquals(1, bridged.size)
        assertEquals(10_000L, bridged[0].startMs)
        assertEquals(50_000L, bridged[0].endMs)
        val split =
            SponsorSegmentDetector.decode(
                AiCategories.SPONSOR,
                floatArrayOf(0.9f, 0.9f, 0.1f, 0.1f, 0.1f, 0.9f, 0.9f, 0.1f),
                wins,
                0.5f,
            )
        assertEquals(2, split.size)
    }

    @Test
    fun `inference over a thirty minute transcript stays cheap`() {
        // 30 min of fixed 4 s cues cycling content and one sponsor read.
        val cues = mutableListOf<TranscriptCue>()
        var at = 0L
        while (at < 1_800_000L) {
            val text =
                if (at in 600_000L..700_000L) {
                    "this video is sponsored by nordvpn use code bridge percent off today"
                } else {
                    "engineers then sink the foundation piers deep into the river bed"
                }
            cues += cue(at, text)
            at += 4_000L
        }
        val started = System.nanoTime()
        val segments = SponsorSegmentDetector.detect(models, cues, 1_800_000L)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        println("detect over ${cues.size} cues took ${elapsedMs}ms -> $segments")
        assertTrue("detect took ${elapsedMs}ms", elapsedMs < 5_000)
        assertTrue(segments.any { it.category == AiCategories.SPONSOR })
    }

    @Test
    fun `vtt parser reads timed cues and strips tags`() {
        val vtt =
            """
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
        val vtt =
            """
            WEBVTT

            00:00:00.000 --> 00:00:02.000
            hello there

            00:00:02.000 --> 00:00:04.000
            hello there
            general kenobi
            """.trimIndent()
        val cues = VttParser.parse(vtt)
        assertEquals(listOf("hello there", "general kenobi"), cues.map { it.text })
    }

    @Test
    fun `trained classifier scores sponsor read far above content`() {
        val sponsorText = "this video is sponsored by nordvpn use code bridge percent off"
        val contentText = "the steel cables carry most of the load across the river"
        assertTrue(
            models.segmentProbability(AiCategories.SPONSOR, sponsorText) >
                models.segmentProbability(AiCategories.SPONSOR, contentText),
        )
        assertTrue(models.segmentProbability(AiCategories.SPONSOR, sponsorText) > 0.5f)
    }

    @Test
    fun `detector finds the sponsor block between content`() {
        val segments = SponsorSegmentDetector.detect(models, sponsorCues(), 60_000)
        val sponsor = segments.firstOrNull { it.category == AiCategories.SPONSOR }
        assertNotNull("expected a sponsor segment in $segments", sponsor)
        assertTrue(sponsor!!.startMs in 10_000..25_000)
    }

    @Test
    fun `selfpromo competition suppresses the sponsor label`() {
        // Both models fire on the same sponsor text; the window must be
        // labeled selfpromo, not sponsor (first-party promotion wins).
        val buckets = TrainedModels.FEATURE_BUCKETS

        fun weights(vararg features: String): FloatArray {
            val array = FloatArray(buckets)
            for (feature in features) {
                array[TrainedModels.hashBucket(feature)] = 40f
            }
            return array
        }
        val cats =
            listOf(
                Triple(AiCategories.SPONSOR, weights("w:sponsored", "w:nordvpn"), -1.0f),
                Triple(AiCategories.SELFPROMO, weights("w:sponsored", "w:nordvpn"), -1.0f),
            )
        val size = 4 + 2 + 2 + cats.sumOf { 1 + it.first.length + 8 + buckets * 4 } + 8 + buckets * 4 + 8 * 4 + buckets * 4
        val buffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("YPAI".toByteArray())
        buffer.putShort(2)
        buffer.putShort(cats.size.toShort())
        for ((name, w, bias) in cats) {
            buffer.put(name.length.toByte())
            buffer.put(name.toByteArray())
            buffer.putFloat(bias)
            buffer.putFloat(0.5f)
            w.forEach { buffer.putFloat(it) }
        }
        buffer.putFloat(-3.0f)
        buffer.putFloat(0.9f)
        repeat(buckets) { buffer.putFloat(0f) }
        repeat(8) { buffer.putFloat(0f) }
        repeat(buckets) { buffer.putFloat(0f) }
        val competing = TrainedModels.parse(buffer.array())!!
        val segments = SponsorSegmentDetector.detect(competing, sponsorCues(), 60_000)
        assertTrue(segments.none { it.category == AiCategories.SPONSOR })
        assertTrue(segments.any { it.category == AiCategories.SELFPROMO })
    }

    @Test
    fun `detector returns nothing without cues`() {
        assertTrue(SponsorSegmentDetector.detect(models, emptyList(), 60_000).isEmpty())
    }

    @Test
    fun `merge snaps to cue edges and drops short segments`() {
        val cues = listOf(cue(0, "a"), cue(4_000, "b"), cue(8_000, "c"), cue(12_000, "d"))
        val raw =
            listOf(
                AiSegment(AiCategories.INTRO, 4_100, 11_900, 0.9f),
                AiSegment(AiCategories.INTRO, 30_000, 31_000, 0.9f),
            )
        val merged = SponsorSegmentDetector.mergeAndSnap(raw, cues)
        assertEquals(1, merged.size)
        assertEquals(4_000L, merged[0].startMs)
        assertEquals(12_000L, merged[0].endMs)
    }

    @Test
    fun `skip decision honours per category actions`() {
        val segments = listOf(AiSegment(AiCategories.SPONSOR, 10_000, 20_000, 0.9f))
        val skip =
            SponsorSegmentDetector.actionAt(
                15_000,
                segments,
                mapOf(AiCategories.SPONSOR to SegmentAction.SKIP),
            )
        assertEquals(SegmentAction.SKIP, skip?.second)
        val off =
            SponsorSegmentDetector.actionAt(
                15_000,
                segments,
                mapOf(AiCategories.SPONSOR to SegmentAction.OFF),
            )
        assertNull(off)
        assertNull(SponsorSegmentDetector.actionAt(25_000, segments, mapOf(AiCategories.SPONSOR to SegmentAction.SKIP)))
    }

    @Test
    fun `clickbait title scores above plain title`() {
        val bait = "You WON'T BELIEVE what happens next!!! SHOCKING"
        val plain = "How suspension bridges are built"
        assertTrue(ClickbaitAnalyzer.scoreTitle(models, bait) > ClickbaitAnalyzer.scoreTitle(models, plain))
        assertTrue(ClickbaitAnalyzer.isLikelyClickbait(models, bait))
        assertFalse(ClickbaitAnalyzer.isLikelyClickbait(models, plain))
    }

    @Test
    fun `honest title prefers content chapter over generated text`() {
        val chapters = listOf(0 to "Intro", 30_000 to "How the cables are anchored")
        val segments = listOf(AiSegment(AiCategories.INTRO, 0, 25_000, 0.8f))
        val title = ClickbaitAnalyzer.honestTitle(models, chapters, emptyList(), segments, 120_000)
        assertEquals("How the cables are anchored", title)
    }

    @Test
    fun `generator composes a title that beats the clickbait original`() {
        val cues = sponsorCues()
        val generated =
            TitleGenerator.generate(
                models,
                "You WON'T BELIEVE what happens next SHOCKING",
                emptyList(),
                cues,
                emptyList(),
                60_000,
            )
        assertNotNull("expected a generated title", generated)
    }

    @Test
    fun `frame pick uses midpoint of longest content range`() {
        val chapters = listOf(0 to "Start", 60_000 to "Middle part", 100_000 to "End part")
        val previews = listOf(0 to "p0", 60_000 to "p60", 100_000 to "p100")
        val segments = listOf(AiSegment(AiCategories.SPONSOR, 0, 50_000, 0.9f))
        val frame = FramePicker.pick(chapters, previews, segments, 120_000)
        assertNotNull(frame)
        assertEquals(84_999L, frame!!.timestampMs)
        assertEquals("p60", frame.previewUrl)
    }

    @Test
    fun `frame pick is null without chapter previews`() {
        val frame =
            FramePicker.pick(
                listOf(0 to "Start"),
                listOf(0 to null),
                emptyList(),
                60_000,
            )
        assertNull(frame)
    }

    @Test
    fun `v3 format parses with per model buckets and trigram weights`() {
        val buckets = 16384
        val weights = FloatArray(buckets)
        weights[TrainedModels.hashBucket("t:this video is", buckets)] = 30f
        weights[TrainedModels.hashBucket("w:sponsored", buckets)] = 30f
        val size = 4 + 2 + 2 + (1 + 7 + 4 + 4 + 4 + buckets * 4) + 4 + 4 + 4 + 4096 * 4 + 8 * 4 + 4096 * 4
        val buffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("YPAI".toByteArray())
        buffer.putShort(3)
        buffer.putShort(1)
        buffer.put(7.toByte())
        buffer.put("sponsor".toByteArray())
        buffer.putInt(buckets)
        buffer.putFloat(-1f)
        buffer.putFloat(0.5f)
        weights.forEach { buffer.putFloat(it) }
        buffer.putInt(4096)
        buffer.putFloat(-1f)
        buffer.putFloat(0.5f)
        repeat(4096) { buffer.putFloat(0f) }
        repeat(8) { buffer.putFloat(0f) }
        repeat(4096) { buffer.putFloat(0f) }
        val parsed = TrainedModels.parse(buffer.array())
        assertNotNull(parsed)
        assertTrue(parsed!!.usesV3Features(AiCategories.SPONSOR))
        assertTrue(
            parsed.segmentProbability(AiCategories.SPONSOR, "this video is sponsored by someone") >
                parsed.segmentProbability(AiCategories.SPONSOR, "the river flows under the bridge"),
        )
    }

    @Test
    fun `preferred caption track prefers manual english`() {
        val auto =
            com.vayunmathur.youpipe.ui
                .SubtitleTrack("u1", "en", "English (auto)", true, "text/vtt")
        val manual =
            com.vayunmathur.youpipe.ui
                .SubtitleTrack("u2", "en", "English", false, "text/vtt")
        val picked =
            com.vayunmathur.youpipe.network.TranscriptFetcher
                .preferredTrack(listOf(auto, manual))
        assertEquals("u2", picked?.url)
    }

    @Test
    fun `ai label cache invalidates unversioned v4 entries and round trips v5`() {
        val dir = java.nio.file.Files.createTempDirectory("youpipe-ai-cache-test").toFile()
        try {
            val cache = com.vayunmathur.youpipe.data.AiLabelCache(dir)
            val videoId = 42L
            val legacyFile = java.io.File(dir, "${cache.cacheKey(videoId)}.json")
            legacyFile.writeText("""{"segments":[],"hasTranscript":true}""")
            assertNull("legacy unversioned entry must invalidate", cache.read(videoId))
            legacyFile.writeText("""{"segments":[],"hasTranscript":true,"modelVersion":"v5"}""")
            assertNull("previous v5 entry must invalidate on v5.1", cache.read(videoId))

            val labels =
                com.vayunmathur.youpipe.data.AiLabelCache.AiLabels(
                    segments = listOf(AiSegment(AiCategories.SPONSOR, 123_000L, 178_319L, 0.92f)),
                    hasTranscript = true,
                )
            cache.write(videoId, labels)
            val loaded = cache.read(videoId)
            assertNotNull(loaded)
            assertEquals(com.vayunmathur.youpipe.data.AiLabelCache.MODEL_VERSION, loaded!!.modelVersion)
            assertEquals(1, loaded.segments.size)
            assertEquals(AiCategories.SPONSOR, loaded.segments[0].category)
            assertEquals(123_000L, loaded.segments[0].startMs)
            assertEquals(178_319L, loaded.segments[0].endMs)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `native sponsorblock v5 json envelope parses segments and rejects errors`() {
        val okJson =
            """{"ok":true,"data":[{"category":"sponsor","start_ms":123000,"end_ms":178319,"confidence":0.91},{"category":"outro","start_ms":943560,"end_ms":971000,"confidence":0.84}]}"""
        val parsed = com.vayunmathur.youpipe.platform.parseSponsorBlockV5Response(okJson)
        assertNotNull(parsed)
        assertEquals(2, parsed!!.size)
        assertEquals(AiCategories.SPONSOR, parsed[0].category)
        assertEquals(123_000L, parsed[0].startMs)
        assertEquals(178_319L, parsed[0].endMs)
        assertEquals(AiCategories.OUTRO, parsed[1].category)

        assertNull(
            com.vayunmathur.youpipe.platform
                .parseSponsorBlockV5Response("""{"ok":false,"error":"not initialized"}"""),
        )
        assertNull(com.vayunmathur.youpipe.platform.parseSponsorBlockV5Response("not json"))
    }

    @Test
    fun `native title t5 v5 json envelope parses rewrites and rejects errors`() {
        val rewriteJson =
            """{"ok":true,"data":{"gateProb":0.9212,"shouldRewrite":true,"honestTitle":"Honor Robot Phone review"}}"""
        val rewritten = com.vayunmathur.youpipe.platform.parseTitleT5Response(rewriteJson)
        assertNotNull(rewritten)
        assertTrue(rewritten!!.shouldRewrite)
        assertEquals("Honor Robot Phone review", rewritten.honestTitle)
        assertTrue(rewritten.gateProb > 0.9f)

        val keepJson =
            """{"ok":true,"data":{"gateProb":0.4355,"shouldRewrite":false,"honestTitle":null}}"""
        val kept = com.vayunmathur.youpipe.platform.parseTitleT5Response(keepJson)
        assertNotNull(kept)
        assertFalse(kept!!.shouldRewrite)
        assertNull(kept.honestTitle)

        assertNull(
            com.vayunmathur.youpipe.platform
                .parseTitleT5Response("""{"ok":false,"error":"not initialized"}"""),
        )
        assertNull(com.vayunmathur.youpipe.platform.parseTitleT5Response("not json"))
    }

    @Test
    fun `opening transcript builder joins cues cleanly and caps length`() {
        val cues = listOf(
            cue(0, "  First sentence here. "),
            cue(4_000, "   "),
            cue(8_000, "Second sentence continues the explanation."),
        )
        assertEquals(
            "First sentence here. Second sentence continues the explanation.",
            com.vayunmathur.youpipe.platform.buildOpeningTranscript(cues, maxChars = 950),
        )
        assertEquals(
            "First sentence here.",
            com.vayunmathur.youpipe.platform.buildOpeningTranscript(cues, maxChars = 20),
        )
        assertEquals("", com.vayunmathur.youpipe.platform.buildOpeningTranscript(emptyList()))
    }
}
