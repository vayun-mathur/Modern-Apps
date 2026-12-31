package com.vayunmathur.news.domain

/**
 * A **story**: the articles the *server* grouped under one
 * `story_id`, or a single article when the server gave it no
 * `story_id`. The feed is a list of stories, not a flat article list.
 *
 * The client makes **no grouping decisions**: [StoryGrouping] is
 * purely mechanical (see its KDoc). It never compares headlines,
 * entities, keywords or timestamps to decide membership, so two
 * articles the server did not group are never shown as one story,
 * however similar they look.
 *
 * [id] is `srv:<serverStoryId>` for a server-grouped story, else the
 * sole article's URL verbatim. (Verbatim, never normalised: cached rows
 * are keyed by the raw URL, and two distinct rows can normalise to the
 * same string, so a normalised id would give two stories one identity.)
 * It is carried in `Route.Story` — never in ViewModel selection state.
 *
 * [articles] are all members sorted earliest → latest (unknown
 * timestamps last, then URL), so a story page reads as a timeline of
 * how coverage developed. [representative] is the earliest member
 * (tie-broken by image, more keywords, then URL); [title] is the
 * server-provided `story_title` verbatim when present, else the
 * representative's own headline.
 */
data class Story(
    val id: String,
    val representative: FeedArticle,
    val articles: List<FeedArticle>,
) {
    /** Server canonical title verbatim if present, else representative's. */
    val title: String

    /** Server one-liner summary (generated, never extracted text), if any. */
    val oneLiner: String?

    /** Server story id of this story, or null for a singleton. */
    val serverStoryId: String?

    /** Distinct source ids carrying this story, sorted. */
    val sources: List<String>
    val sourceCount: Int

    /**
     * Ranking weight: independent tellings when the server supplied
     * them (`story_independent`, where verbatim wire copies count
     * once), else the raw distinct source count. Display labels keep
     * using [sourceCount] — this is ordering only.
     */
    val rankSourceCount: Int

    /** Earliest known publication, or 0 when every member is unstamped. */
    val firstSeenMillis: Long

    /** Latest known publication (the feed's "last updated"), or 0. */
    val latestMillis: Long

    /** Distinct BCP-47 languages of members, sorted. */
    val languages: List<String>

    /** Normalised primary language subtags of members (empty when all unknown). */
    internal val primaryLanguages: Set<String>

    /**
     * Best hero image: the latest article that carries an image
     * (freshest visual wins), else null. (The representative is the
     * earliest telling; its image is often a stale wire thumbnail.)
     */
    val heroImageUrl: String?

    /** True when any member article comes from a curated outlet. */
    internal val hasCuratedSource: Boolean

    /** True when representative is tagged entertainment without science/technology. */
    internal val entertainmentOnly: Boolean

    init {
        if (articles.size == 1) {
            val sole = articles[0]
            title = sole.serverStoryTitle?.takeIf { it.isNotBlank() } ?: representative.title
            oneLiner = sole.storyOneLiner?.takeIf { it.isNotBlank() }
            serverStoryId = sole.serverStoryId?.takeIf { it.isNotBlank() }
            sources = listOf(sole.sourceId)
            sourceCount = 1
            rankSourceCount = sole.storyIndependentSources ?: 1
            val ts = sole.publishedAtMillis
            firstSeenMillis = if (ts > 0L) ts else 0L
            latestMillis = ts
            val lang = sole.language
            languages = if (lang != null) listOf(lang) else emptyList()
            val primary = DeviceLanguages.primaryLanguage(lang)
            primaryLanguages = if (primary != null) setOf(primary) else emptySet()
            heroImageUrl = sole.imageUrl
            hasCuratedSource = SourceCatalog.isCurated(sole.sourceId)
        } else {
            var foundTitle: String? = null
            var foundOneLiner: String? = null
            var foundStoryId: String? = null
            var foundIndependent: Int? = null
            var minPositiveTs = Long.MAX_VALUE
            var maxTs = Long.MIN_VALUE
            var latestImage: String? = null
            var curated = false
            val distinctSources = HashSet<String>(articles.size)
            var distinctLangs: HashSet<String>? = null
            var primaries: HashSet<String>? = null
            for (article in articles) {
                if (foundTitle == null) {
                    val t = article.serverStoryTitle
                    if (!t.isNullOrBlank()) foundTitle = t
                }
                if (foundOneLiner == null) {
                    val o = article.storyOneLiner
                    if (!o.isNullOrBlank()) foundOneLiner = o
                }
                if (foundStoryId == null) {
                    val s = article.serverStoryId
                    if (!s.isNullOrBlank()) foundStoryId = s
                }
                if (foundIndependent == null && article.storyIndependentSources != null) {
                    foundIndependent = article.storyIndependentSources
                }
                distinctSources.add(article.sourceId)
                if (!curated && SourceCatalog.isCurated(article.sourceId)) curated = true
                val ts = article.publishedAtMillis
                if (ts > 0L && ts < minPositiveTs) minPositiveTs = ts
                if (ts > maxTs) maxTs = ts
                if (article.imageUrl != null) latestImage = article.imageUrl
                val lang = article.language
                if (lang != null) {
                    val langs = distinctLangs ?: HashSet<String>(4).also { distinctLangs = it }
                    if (langs.add(lang)) {
                        DeviceLanguages.primaryLanguage(lang)?.let { p ->
                            val ps = primaries ?: HashSet<String>(4).also { primaries = it }
                            ps.add(p)
                        }
                    }
                }
            }
            title = foundTitle ?: representative.title
            oneLiner = foundOneLiner
            serverStoryId = foundStoryId
            val sortedSources = distinctSources.toMutableList().apply { sort() }
            sources = sortedSources
            sourceCount = sortedSources.size
            rankSourceCount = foundIndependent ?: sourceCount
            firstSeenMillis = if (minPositiveTs == Long.MAX_VALUE) 0L else minPositiveTs
            latestMillis = if (maxTs == Long.MIN_VALUE) 0L else maxTs
            languages = distinctLangs?.toMutableList()?.apply { sort() } ?: emptyList()
            primaryLanguages = primaries ?: emptySet()
            heroImageUrl = latestImage
            hasCuratedSource = curated
        }
        val repTopics = representative.topics
        entertainmentOnly =
            repTopics.isNotEmpty() &&
            "entertainment" in repTopics &&
            "science" !in repTopics &&
            "technology" !in repTopics
    }

    /** Card/header label for [sourceCount]: "1 source" or "N sources". */
    val sourceCountLabel: String get() = if (sourceCount == 1) "1 source" else "$sourceCount sources"
    val articleCount: Int get() = articles.size

    /** Union of member sources' category tags, taxonomy order. */
    val categories: List<NewsCategory>
        get() = NewsCategory.entries.filter { cat -> articles.any { cat in SourceCatalog.categoriesOf(it.sourceId) } }

    /**
     * Whether this story may show under the device-language filter:
     * any member article's language is one of [allowedLanguages]
     * (primary subtags from [DeviceLanguages]). Stories with no
     * language information always show.
     */
    fun matchesLanguages(allowedLanguages: Set<String>): Boolean {
        if (allowedLanguages.isEmpty() || languages.isEmpty()) return true
        // When a member had a raw language tag that didn't normalise to a primary,
        // DeviceLanguages.allows treats it as unknown (allowed).
        if (primaryLanguages.isEmpty()) return true
        for (primary in primaryLanguages) {
            if (primary in allowedLanguages) return true
        }
        return languages.size > primaryLanguages.size &&
            languages.any { DeviceLanguages.primaryLanguage(it) == null }
    }

    /** Whether any member's source matches [category] (null = All). */
    fun matchesCategory(category: NewsCategory?): Boolean =
        category == null || articles.any { SourceCatalog.matchesCategory(it.sourceId, category) }

    /**
     * Whether this story belongs in the feed for [category] as the user
     * sees it ([SourceCatalog.matchesFeedFilter]): for Local, the
     * representative's source region must match the user's [location];
     * with no location set, no story is Local.
     */
    fun matchesFeedFilter(
        category: NewsCategory?,
        location: String?,
        localSourceIds: Set<String>? = null,
    ): Boolean =
        when (category) {
            null -> true
            // Local files by the representative too: any-member
            // filing let national wire stories carried by one local
            // outlet (and dozens of outlets elsewhere) pose as local
            // news. The representative must be an outlet from the
            // user's set location (never device location, never
            // substituted).
            NewsCategory.LOCAL -> {
                val allowedIds = localSourceIds ?: SourceCatalog.localSourceIdsFor(location)
                allowedIds.isNotEmpty() &&
                    representative.sourceId in allowedIds &&
                    !LocalRelevance.isExcludedAsNonLocalWire(this, location, allowedIds)
            }
            // Topic tabs follow the representative, like the
            // geographic tabs: any-member filing put the Journey
            // drummer's obituary at the top of Science and a Gaza
            // strike at the top of Technology, because one of ~20
            // members was a topic-tagged outlet or had a classifier
            // hit on a variant headline. The representative files by
            // its source tag OR its own headline topics, so a
            // generalist's science/tech story still files here, with
            // TopicRelevance blocking music/entertainment/sports false
            // positives from leaking into Science.
            NewsCategory.SCIENCE ->
                SourceCatalog.matchesCategory(representative.sourceId, NewsCategory.SCIENCE) ||
                    (
                        "science" in representative.topics &&
                            !TopicRelevance.isScienceFalsePositive(title, representative.topics)
                    )
            NewsCategory.TECHNOLOGY ->
                SourceCatalog.matchesCategory(representative.sourceId, NewsCategory.TECHNOLOGY) ||
                    "technology" in representative.topics
            // Geographic tabs follow the representative (lead)
            // article's source: any-member union filed a Spanish
            // World-source Chelsea-Liverpool live blog under US
            // because one later member was a US-tagged outlet.
            else -> SourceCatalog.matchesFeedFilter(representative.sourceId, category, location)
        }
}

/**
 * Mechanical story construction — the *only* grouping rule in the app:
 *
 *  - Articles sharing the exact same non-blank server `storyId`
 *    (`FeedArticle.serverStoryId`, from `story_id` in `news.json`)
 *    form one story, in that key only.
 *  - Every article with a null/blank `storyId` is its own
 *    single-article (singleton) story.
 *
 * Nothing else influences membership: not headline similarity, not
 * entities or keywords, not timestamps, and not ranking (ranking in
 * [FeedRanking] only *orders* the stories built here). An ungrouped
 * article is never merged into a server story, and two different
 * server story ids are never merged — even when their headlines are
 * identical. Server-provided `story_title` / `story_one_liner` are
 * surfaced verbatim via [Story.title] / [Story.oneLiner]; extracted
 * article text is never served to or consumed by the client.
 *
 * Stories are returned in first-appearance order of their key in
 * [articles]; callers that display them re-order with [FeedRanking].
 */
private val STORY_MEMBER_COMPARATOR =
    Comparator<FeedArticle> { a, b ->
        val ta = if (a.publishedAtMillis > 0L) a.publishedAtMillis else Long.MAX_VALUE
        val tb = if (b.publishedAtMillis > 0L) b.publishedAtMillis else Long.MAX_VALUE
        val cmpTs = ta.compareTo(tb)
        if (cmpTs != 0) cmpTs else a.url.compareTo(b.url)
    }

private val STORY_REPRESENTATIVE_COMPARATOR =
    Comparator<FeedArticle> { a, b ->
        val ca = if (SourceCatalog.isCurated(a.sourceId)) 0 else 1
        val cb = if (SourceCatalog.isCurated(b.sourceId)) 0 else 1
        if (ca != cb) return@Comparator ca - cb
        val ta = if (a.publishedAtMillis > 0L) a.publishedAtMillis else Long.MAX_VALUE
        val tb = if (b.publishedAtMillis > 0L) b.publishedAtMillis else Long.MAX_VALUE
        val cmpTs = ta.compareTo(tb)
        if (cmpTs != 0) return@Comparator cmpTs
        val ia = if (a.imageUrl != null) 0 else 1
        val ib = if (b.imageUrl != null) 0 else 1
        if (ia != ib) return@Comparator ia - ib
        val cmpKw = b.keywords.size.compareTo(a.keywords.size)
        if (cmpKw != 0) return@Comparator cmpKw
        a.url.compareTo(b.url)
    }

object StoryGrouping {
    fun group(articles: List<FeedArticle>): List<Story> {
        if (articles.isEmpty()) return emptyList()
        // Exact key only: non-blank server storyId, else a unique
        // singleton entry (never allocates a MutableList or Map bucket key string
        // for singletons when building the final Story list).
        val serverBuckets = HashMap<String, MutableList<FeedArticle>>(articles.size / 4 + 16)
        val orderedEntries = ArrayList<Any>(articles.size)
        for (article in articles) {
            val serverId = article.serverStoryId?.takeIf { it.isNotBlank() }
            if (serverId == null) {
                orderedEntries.add(article)
            } else {
                val existing = serverBuckets[serverId]
                if (existing != null) {
                    existing.add(article)
                } else {
                    val bucket = ArrayList<FeedArticle>(2)
                    bucket.add(article)
                    serverBuckets[serverId] = bucket
                    orderedEntries.add(serverId)
                }
            }
        }
        val out = ArrayList<Story>(orderedEntries.size)
        for (entry in orderedEntries) {
            if (entry is FeedArticle) {
                out.add(Story(id = entry.url, representative = entry, articles = listOf(entry)))
            } else {
                val serverId = entry as String
                val members = serverBuckets[serverId]!!
                if (members.size == 1) {
                    val sole = members[0]
                    out.add(Story(id = "srv:$serverId", representative = sole, articles = members))
                } else {
                    members.sortWith(STORY_MEMBER_COMPARATOR)
                    var rep = members[0]
                    for (i in 1 until members.size) {
                        val cand = members[i]
                        if (STORY_REPRESENTATIVE_COMPARATOR.compare(cand, rep) < 0) rep = cand
                    }
                    out.add(Story(id = "srv:$serverId", representative = rep, articles = members))
                }
            }
        }
        return out
    }
}

/**
 * Stories containing at least one of [hitUrlsInRankOrder] (search hit
 * article URLs in relevance order), in the order their best hit
 * appears — an article match surfaces its whole (server-grouped or
 * singleton) story.
 */
fun List<Story>.orderedBySearchHits(hitUrlsInRankOrder: List<String>): List<Story> {
    if (hitUrlsInRankOrder.isEmpty()) return emptyList()
    val byUrl = HashMap<String, Story>(size * 2)
    forEach { story -> story.articles.forEach { byUrl[it.url] = story } }
    return orderedBySearchHitsFromIndex(hitUrlsInRankOrder, byUrl)
}

/** O(hits) version using a pre-built [storiesByArticleUrl] index (avoids O(corpus) rebuild per keystroke). */
fun orderedBySearchHitsFromIndex(
    hitUrlsInRankOrder: List<String>,
    storiesByArticleUrl: Map<String, Story>,
    allowedLanguages: Set<String> = emptySet(),
): List<Story> {
    if (hitUrlsInRankOrder.isEmpty() || storiesByArticleUrl.isEmpty()) return emptyList()
    val seen = HashSet<String>(hitUrlsInRankOrder.size * 2)
    val out = ArrayList<Story>(hitUrlsInRankOrder.size)
    for (url in hitUrlsInRankOrder) {
        val story = storiesByArticleUrl[url] ?: continue
        if (allowedLanguages.isNotEmpty() && !story.matchesLanguages(allowedLanguages)) continue
        if (seen.add(story.id)) out.add(story)
    }
    return out
}
