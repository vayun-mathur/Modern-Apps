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
    fun rankGroupedStories(stories: List<Story>): List<Story> {
        val referenceMillis = stories.maxOfOrNull { it.latestMillis } ?: 0L
        return stories
                .map { story ->
                    val effectiveCount =
                        story.rankSourceCount +
                            if (story.articles.any { SourceCatalog.isCurated(it.sourceId) }) CURATED_BONUS else 0
                    val ageHours = (referenceMillis - story.latestMillis).coerceAtLeast(0L) / 3_600_000.0
                    val repTopics = story.representative.topics
                    val entertainmentOnly =
                        "entertainment" in repTopics && "science" !in repTopics && "technology" !in repTopics
                    Ranked(
                        story = story,
                        score =
                            (effectiveCount * Math.pow(0.5, ageHours / FRESHNESS_HALF_LIFE_HOURS) +
                                if (story.heroImageUrl != null) IMAGE_BONUS else 0.0) *
                                if (entertainmentOnly) ENTERTAINMENT_FACTOR else 1.0,
                        latestMillis = story.latestMillis,
                        firstSeenMillis = story.firstSeenMillis,
                    )
                }.sortedWith(
                    compareByDescending<Ranked> { it.score }
                        .thenByDescending { it.latestMillis }
                        .thenByDescending { it.firstSeenMillis }
                        .thenBy { it.story.id },
                ).map { it.story }
    }
}
