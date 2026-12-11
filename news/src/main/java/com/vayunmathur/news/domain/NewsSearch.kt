package com.vayunmathur.news.domain

/**
 * On-device search ranking over the local corpus. Pure and total.
 *
 * Corpus + ceiling: this ranks candidates the repository already pulled
 * from Room with `LIKE` queries (titles / keywords / source ids on the
 * stubs, `blocksJson` on downloaded bodies). The cache is pruned to
 * ~500 stubs and bodies exist only for articles the user has opened,
 * so a `LIKE` scan is a few hundred rows / a few MB of JSON at most —
 * no FTS index is warranted at this scale. If the cache cap ever grows
 * by an order of magnitude, move bodies to an FTS table instead.
 *
 * Ranking tiers:
 * 0. title matches, 1. source-name / keyword matches, 2. body-only matches.
 * Inside a tier, a candidate matching more distinct query terms (across
 * title, source name and keywords) outranks one matching fewer — an exact
 * multi-term title beats a newer single-term title — an exact-phrase title
 * breaks a term-count tie, and recency breaks remaining ties (newest first).
 */
object NewsSearch {
    /** Sort keys for one matched candidate (tier, term coverage, phrase, article). */
    private data class Ranked(
        val tier: Int,
        val matchedTerms: Int,
        val phraseInTitle: Boolean,
        val article: FeedArticle,
    )

    /** One searchable stub: a [FeedArticle] plus whether its cached body matched. */
    data class Candidate(
        val article: FeedArticle,
        val sourceName: String,
        val bodyHit: Boolean,
    )

    fun rank(
        query: String,
        candidates: List<Candidate>,
        limit: Int = 50,
    ): List<FeedArticle> {
        val phrase = query.trim().lowercase()
        if (phrase.isEmpty()) return emptyList()
        val terms = phrase.split(Regex("\\s+")).filter { it.isNotEmpty() }

        fun String.matches(): Boolean =
            lowercase().let { text -> text.contains(phrase) || terms.any { text.contains(it) } }
        return candidates
            .mapNotNull { candidate ->
                val article = candidate.article
                val tier =
                    when {
                        article.title.matches() -> 0
                        candidate.sourceName.matches() || article.keywords.any { it.matches() } -> 1
                        candidate.bodyHit -> 2
                        else -> return@mapNotNull null
                    }
                // Relevance within the tier: how many distinct query terms the
                // searchable text (title, source name, keywords) actually states.
                // Matching only one of several stated terms must not let recency
                // bury a candidate stating all of them (the limit below would
                // then drop the best match entirely).
                val searchable = listOf(article.title, candidate.sourceName) + article.keywords
                val matchedTerms = terms.count { term -> searchable.any { it.lowercase().contains(term) } }
                val phraseInTitle = article.title.lowercase().contains(phrase)
                Ranked(tier, matchedTerms, phraseInTitle, article)
            }.sortedWith(
                compareBy<Ranked> { it.tier }
                    .thenByDescending { it.matchedTerms }
                    .thenByDescending { it.phraseInTitle }
                    .thenByDescending { it.article.publishedAtMillis },
            ).take(limit)
            .map { it.article }
    }
}
