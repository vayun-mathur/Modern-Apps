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

    private class Ranked(
        val story: Story,
        val score: Double,
        val latestMillis: Long,
        val firstSeenMillis: Long,
    )

    /** Stories in the diversity-managed head of the feed. */
    const val DIVERSITY_WINDOW = 24

    /** Max stories sharing one primary category inside the window. */
    const val DIVERSITY_MAX_PER_CATEGORY = 3

    /**
     * Primary filing of a story for diversity: the representative
     * source's first catalog category, else its first headline topic,
     * else null (never capped).
     */
    private fun primaryCategory(story: Story): String? =
        SourceCatalog.categoriesOf(story.representative.sourceId).firstOrNull()?.name
            ?: story.representative.topics.firstOrNull()

    /**
     * Reorder only the first [DIVERSITY_WINDOW] places so no single
     * category fills the first screenful (five celebrity deaths in a
     * row reads as a broken feed even when each is well-sourced).
     * Stories past the window keep their ranked order; deferred
     * stories follow the window in ranked order.
     */
    fun diversify(ranked: List<Story>): List<Story> {
        if (ranked.size <= DIVERSITY_WINDOW) return ranked
        val head = ArrayList<Story>(DIVERSITY_WINDOW)
        val deferred = ArrayList<Story>()
        val counts = HashMap<String, Int>()
        var index = 0
        while (head.size < DIVERSITY_WINDOW && index < ranked.size) {
            val story = ranked[index++]
            val category = primaryCategory(story)
            val count = category?.let { counts[it] } ?: 0
            if (category != null && count >= DIVERSITY_MAX_PER_CATEGORY) {
                deferred.add(story)
            } else {
                if (category != null) counts[category] = count + 1
                head.add(story)
            }
        }
        // If the window could not fill under the cap, top it up from
        // the deferred stories in ranked order rather than shrinking.
        var d = 0
        while (head.size < DIVERSITY_WINDOW && d < deferred.size) {
            head.add(deferred[d++])
        }
        val rest = ranked.subList(index, ranked.size)
        return head + deferred.drop(d) + rest
    }

    /** Order already-grouped [stories] (grouping done once, ordering/filtering many times). */
    fun rankGroupedStories(stories: List<Story>): List<Story> {
        val referenceMillis = stories.maxOfOrNull { it.latestMillis } ?: 0L
        return diversify(
            stories
                .map { story ->
                    val effectiveCount =
                        story.rankSourceCount +
                            if (story.articles.any { SourceCatalog.isCurated(it.sourceId) }) CURATED_BONUS else 0
                    val ageHours = (referenceMillis - story.latestMillis).coerceAtLeast(0L) / 3_600_000.0
                    Ranked(
                        story = story,
                        score =
                            effectiveCount * Math.pow(0.5, ageHours / FRESHNESS_HALF_LIFE_HOURS) +
                                if (story.heroImageUrl != null) IMAGE_BONUS else 0.0,
                        latestMillis = story.latestMillis,
                        firstSeenMillis = story.firstSeenMillis,
                    )
                }.sortedWith(
                    compareByDescending<Ranked> { it.score }
                        .thenByDescending { it.latestMillis }
                        .thenByDescending { it.firstSeenMillis }
                        .thenBy { it.story.id },
                ).map { it.story },
        )
    }
}
