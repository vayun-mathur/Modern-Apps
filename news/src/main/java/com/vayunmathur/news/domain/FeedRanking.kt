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
 * The one feed ordering is source-count-first:
 * ```
 * 1. descending effective count: independent source count
 *    ([Story.rankSourceCount]: verbatim wire copies count once, so
 *    a copy-pasted wire story does not outrank independently
 *    reported coverage) plus [CURATED_BONUS] when any member comes
 *    from a curated outlet ([SourceCatalog.isCurated]), so the
 *    hand-picked wires are not buried under mirror-network volume
 * 2. descending recency ([Story.latestMillis], newest first)
 * 3. descending [Story.firstSeenMillis], then [Story.id], so the
 *    order is deterministic for equal-count, equal-time stories
 * ```
 * Rank keys are computed once per story before sorting: over a
 * six-figure story list, a comparator that rescans a story's
 * articles on every comparison makes tab switches take minutes.
 */
object FeedRanking {
    /** Group [articles] into stories and order them for the feed. */
    fun rankStories(articles: List<FeedArticle>): List<Story> = rankGroupedStories(StoryGrouping.group(articles))

    /** Bonus added to the effective count of curated-outlet stories. */
    const val CURATED_BONUS = 2

    private class Ranked(
        val story: Story,
        val effectiveCount: Int,
        val latestMillis: Long,
        val firstSeenMillis: Long,
    )

    /** Order already-grouped [stories] (grouping done once, ordering/filtering many times). */
    fun rankGroupedStories(stories: List<Story>): List<Story> =
        stories
            .map { story ->
                Ranked(
                    story = story,
                    effectiveCount =
                        story.rankSourceCount +
                            if (story.articles.any { SourceCatalog.isCurated(it.sourceId) }) CURATED_BONUS else 0,
                    latestMillis = story.latestMillis,
                    firstSeenMillis = story.firstSeenMillis,
                )
            }
            .sortedWith(
                compareByDescending<Ranked> { it.effectiveCount }
                    .thenByDescending { it.latestMillis }
                    .thenByDescending { it.firstSeenMillis }
                    .thenBy { it.story.id },
            )
            .map { it.story }
}
