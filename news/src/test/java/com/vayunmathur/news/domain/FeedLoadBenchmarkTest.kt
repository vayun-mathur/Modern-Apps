package com.vayunmathur.news.domain

import kotlin.test.Test
import kotlin.test.assertEquals

/** Local timing harness: realistic 2,500-article feed (real size 2026-12-02). */
class FeedLoadBenchmarkTest {
    @Test fun benchmarkParseMergeGroup() {
        val ids = SourceCatalog.sources.map { it.id }
        println("BENCH catalog sources=${ids.size}")
        // Worst-realistic: sources spread across whole catalog (late ids scan farthest)
        val sb = StringBuilder()
        sb.append("{\"generated_at\":\"2026-12-02T02:12:04Z\",\"articles\":[")
        for (i in 0 until 2500) {
            if (i > 0) sb.append(',')
            val src = ids[(i * 37) % ids.size]
            sb.append(
                "{\"title\":\"Benchmark story number $i about a developing event\",\"url\":\"https://example.com/a$i\",\"source\":\"$src\",\"published_at\":\"2026-12-02T01:00:00Z\",\"metered\":false,\"language\":\"en\",\"story_id\":\"s-${i / 2}\"}",
            )
        }
        sb.append("]}")
        val text = sb.toString()
        println("BENCH fixture bytes=${text.length}")
        // warm (catalog load)
        ServerFeedParser.parse(text)
        repeat(5) { iter ->
            var t0 = System.nanoTime()
            val parsed = ServerFeedParser.parse(text)
            val tParse = (System.nanoTime() - t0) / 1_000_000
            t0 = System.nanoTime()
            val merged = FeedMerger.merge(listOf(parsed), limit = 500)
            val tMerge = (System.nanoTime() - t0) / 1_000_000
            t0 = System.nanoTime()
            val stories = FeedRanking.rankGroupedStories(StoryGrouping.group(merged))
            val tGroup = (System.nanoTime() - t0) / 1_000_000
            println(
                "BENCH iter=$iter parsed=${parsed.size} merged=${merged.size} stories=${stories.size} parseMs=$tParse mergeMs=$tMerge groupRankMs=$tGroup",
            )
            assertEquals(2500, parsed.size)
        }
        // catalog lookup micro
        var t0 = System.nanoTime()
        var hits = 0
        repeat(2500) { i -> if (SourceCatalog.byId(ids[(i * 37) % ids.size]) != null) hits++ }
        println("BENCH byId x2500 ms=${(System.nanoTime() - t0) / 1_000_000} hits=$hits")
    }
}
