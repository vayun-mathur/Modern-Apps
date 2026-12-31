package com.vayunmathur.news.domain

/**
 * Client-side feed ordering over the merged corpus. The server's
 * `news.json` stays newest-first; this is applied on device only, over
 * whatever category filter already narrowed the corpus. Search never
 * goes through here — it keeps its [NewsSearch] relevance ranking.
 *
 * Stories come from [StoryGrouping]: articles sharing the exact
 * server `storyId` form one story; every article without one is a
 * singleton story. Ranking only *orders* those stories — it never
 * merges, splits, or otherwise influences membership.
 *
 * The one feed ordering is a freshness-decayed importance score:
 * ```
 * score = effectiveCount * 0.5^(ageHours / FRESHNESS_HALF_LIFE_HOURS)
 *         + (IMAGE_BONUS when the story has a hero image)
 * effectiveCount = independent source count ([Story.rankSourceCount]:
 *    verbatim wire copies count once, so a copy-pasted wire story
 *    does not outrank independently reported coverage) plus
 *    [CURATED_BONUS] when any member comes from a curated outlet
 *    ([SourceCatalog.isCurated]), so the hand-picked wires are not
 *    buried under mirror-network volume.
 * age = the story's [Story.latestMillis] behind the freshest story
 *    in the ranked set (never the wall clock, so ordering is stable
 *    for a fixed corpus and testable without a clock seam).
 * ```
 * Pure source-count order let a 40-hour-old much-copied story sit
 * on top of the front page indefinitely; decay keeps importance
 * dominant for a few hours and then hands the top to fresher
 * coverage. Ties fall to newest, then [Story.firstSeenMillis], then
 * [Story.id], so the order is deterministic.
 *
 * Rank keys are computed once per story before sorting: over a
 * six-figure story list, a comparator that rescans a story's
 * articles on every comparison makes tab switches take minutes.
 */
object FeedRanking {
    /** Group [articles] into stories and order them for the feed. */
    fun rankStories(articles: List<FeedArticle>): List<Story> = rankGroupedStories(StoryGrouping.group(articles))

    /** Bonus added to the effective count of curated-outlet stories. */
    const val CURATED_BONUS = 2

    /** Hours over which a story's effective count halves with age. */
    const val FRESHNESS_HALF_LIFE_HOURS = 18.0

    /** Flat score bonus for stories with a hero image (visual front page). */
    const val IMAGE_BONUS = 0.5

    /**
     * Score multiplier for entertainment-only stories (server
     * `entertainment` headline topic, no science/technology): celebrity
     * volume stays visible but stops crowding hard news off the top.
     */
    const val ENTERTAINMENT_FACTOR = 0.6

    private class Ranked(
        val story: Story,
        val score: Double,
        val latestMillis: Long,
        val firstSeenMillis: Long,
    )

    /** Order already-grouped [stories] (grouping done once, ordering/filtering many times). */
    fun rankGroupedStories(
        stories: List<Story>,
        localLocation: String? = null,
        localSourceIds: Set<String>? = null,
    ): List<Story> {
        val size = stories.size
        if (size <= 1) return stories
        var referenceMillis = Long.MIN_VALUE
        for (i in 0 until size) {
            val latest = stories[i].latestMillis
            if (latest > referenceMillis) referenceMillis = latest
        }
        if (referenceMillis == Long.MIN_VALUE) referenceMillis = 0L
        val useLocalRelevance = !localLocation.isNullOrBlank()
        val ranked =
            Array(size) { i ->
                val story = stories[i]
                val latest = story.latestMillis
                val sourceWeight =
                    if (useLocalRelevance && localSourceIds != null) {
                        story.sources.count { it in localSourceIds }.coerceAtLeast(1)
                    } else {
                        story.rankSourceCount
                    }
                val effectiveCount = sourceWeight + if (story.hasCuratedSource) CURATED_BONUS else 0
                val ageHours = (referenceMillis - latest).coerceAtLeast(0L) / 3_600_000.0
                val baseScore =
                    effectiveCount * Math.pow(0.5, ageHours / FRESHNESS_HALF_LIFE_HOURS) +
                        if (story.heroImageUrl != null) IMAGE_BONUS else 0.0
                val afterEntertainment =
                    if (story.entertainmentOnly) baseScore * ENTERTAINMENT_FACTOR else baseScore
                val finalScore =
                    if (useLocalRelevance) {
                        afterEntertainment * LocalRelevance.rankMultiplier(story, localLocation)
                    } else {
                        afterEntertainment
                    }
                Ranked(
                    story = story,
                    score = finalScore,
                    latestMillis = latest,
                    firstSeenMillis = story.firstSeenMillis,
                )
            }
        java.util.Arrays.sort(ranked, RANKED_COMPARATOR)
        val out = ArrayList<Story>(size)
        for (entry in ranked) out.add(entry.story)
        return out
    }

    private val RANKED_COMPARATOR =
        Comparator<Ranked> { a, b ->
            val cmpScore = b.score.compareTo(a.score)
            if (cmpScore != 0) return@Comparator cmpScore
            val cmpLatest = b.latestMillis.compareTo(a.latestMillis)
            if (cmpLatest != 0) return@Comparator cmpLatest
            val cmpFirst = b.firstSeenMillis.compareTo(a.firstSeenMillis)
            if (cmpFirst != 0) return@Comparator cmpFirst
            a.story.id.compareTo(b.story.id)
        }
}
