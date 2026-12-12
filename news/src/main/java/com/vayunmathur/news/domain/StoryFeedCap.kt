package com.vayunmathur.news.domain

/**
 * Story-aware cap for the server feed before it enters the Room
 * cache. A flat newest-first take(limit) (the old `FeedMerger` cap
 * at 500) cuts the older members of the most-covered stories first:
 * measured on the live 2,500-article feed it collapsed the largest
 * groupings to 7, 4, 3, 3, 2 sources, California from 4 stories to
 * 1, and Science from 5 stories to 0.
 *
 * Instead: group and rank exactly as the feed does ([FeedRanking]),
 * keep whole stories in that order while they fit, then fill any
 * remaining room with the newest unselected articles. Output order
 * is story-rank order (the cache re-groups and re-ranks on read, so
 * this order only decides *what survives*, never display order).
 */
object StoryFeedCap {
    fun cap(
        articles: List<FeedArticle>,
        limit: Int,
    ): List<FeedArticle> {
        if (articles.size <= limit || limit <= 0) return articles
        val ranked = FeedRanking.rankStories(articles)
        val selected = HashSet<String>()
        val out = mutableListOf<FeedArticle>()
        for (story in ranked) {
            if (out.size + story.articles.size > limit) continue
            for (article in story.articles) {
                if (selected.add(article.url)) out += article
            }
        }
        if (out.size < limit) {
            val rest =
                articles
                    .filter { it.url !in selected }
                    .sortedByDescending { it.publishedAtMillis }
            for (article in rest) {
                if (out.size >= limit) break
                if (selected.add(article.url)) out += article
            }
        }
        return out
    }
}
