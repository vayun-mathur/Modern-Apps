package com.vayunmathur.news.domain

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CuratedFeedQueryTest {
    private val fixedNowMs = Instant.parse("2026-12-27T12:00:00Z").toEpochMilli()

    private fun story(
        id: String,
        sourceId: String,
        title: String,
        publishedIso: String? = "2026-12-27T06:00:00Z",
        oneLiner: String? = null,
        keywords: List<String> = emptyList(),
        topics: List<String> = emptyList(),
        language: String? = "en",
        url: String = "https://$sourceId.example/$id",
        extraArticles: List<FeedArticle> = emptyList(),
    ): Story {
        val ts = publishedIso?.let { Instant.parse(it).toEpochMilli() } ?: 0L
        val rep =
            FeedArticle(
                url = url,
                sourceId = sourceId,
                title = title,
                publishedAtMillis = ts,
                keywords = keywords,
                language = language,
                serverStoryId = id,
                storyOneLiner = oneLiner,
                topics = topics,
            )
        return Story(
            id = "srv:$id",
            representative = rep,
            articles = listOf(rep) + extraArticles,
        )
    }

    private fun parseOk(query: String): CuratedFeedExpr {
        val result = CuratedFeedQuery.parse(query)
        return assertIs<ParseResult.Success>(result, "Expected valid query '$query' but got $result").expr
    }

    private fun parseErr(query: String): ParseResult.Error {
        val result = CuratedFeedQuery.parse(query)
        return assertIs<ParseResult.Error>(result, "Expected error for '$query' but got $result")
    }

    // --- Boolean operators, precedence, parentheses, implicit AND ---

    @Test fun precedence_notBindsTighterThanAndWhichBindsTighterThanOr() {
        val expr = parseOk("source=bbc OR source=npr AND NOT topic=science")
        val or = assertIs<CuratedFeedExpr.Or>(expr)
        val left = assertIs<CuratedFeedExpr.TextPredicate>(or.left)
        assertEquals(QueryField.SOURCE, left.field)
        assertEquals("bbc", left.value)
        val right = assertIs<CuratedFeedExpr.And>(or.right)
        assertIs<CuratedFeedExpr.TextPredicate>(right.left)
        assertIs<CuratedFeedExpr.Not>(right.right)

        val bbcSci = story("1", "bbc", "BBC Science", topics = listOf("science"))
        val nprSci = story("2", "npr", "NPR Science", topics = listOf("science"))
        val nprWorld = story("3", "npr", "NPR News")
        assertTrue(expr.matches(bbcSci, fixedNowMs))
        assertFalse(expr.matches(nprSci, fixedNowMs))
        assertTrue(expr.matches(nprWorld, fixedNowMs))
    }

    @Test fun parenthesesOverrideDefaultPrecedence() {
        val expr = parseOk("(source=bbc OR source=npr) AND NOT topic=science")
        val bbcSci = story("1", "bbc", "BBC Science", topics = listOf("science"))
        val bbcNews = story("2", "bbc", "BBC News")
        val nprNews = story("3", "npr", "NPR News")
        assertFalse(expr.matches(bbcSci, fixedNowMs))
        assertTrue(expr.matches(bbcNews, fixedNowMs))
        assertTrue(expr.matches(nprNews, fixedNowMs))
    }

    @Test fun implicitAndBetweenAdjacentTermsAndGroups() {
        val expr = parseOk("source=techcrunch climate (chip OR battery)")
        val hit = story("1", "techcrunch", "Climate battery startup")
        val miss = story("2", "techcrunch", "Climate summit")
        assertTrue(expr.matches(hit, fixedNowMs))
        assertFalse(expr.matches(miss, fixedNowMs))
    }

    @Test fun caseInsensitiveOperatorsAndDoubleNegation() {
        val expr = parseOk("source=bbc and (topic=world or not -climate)")
        val bbcClimate = story("1", "bbc", "Climate update")
        assertTrue(expr.matches(bbcClimate, fixedNowMs))

        val doubleNeg = parseOk("NOT NOT climate")
        assertTrue(doubleNeg.matches(bbcClimate, fixedNowMs))
        assertFalse(doubleNeg.matches(story("2", "bbc", "Markets open"), fixedNowMs))
    }

    @Test fun unaryMinusNegatesPredicateTermAndGroup() {
        val expr = parseOk("source=bbc -climate -(topic=technology OR topic=science)")
        assertTrue(expr.matches(story("1", "bbc", "City council vote"), fixedNowMs))
        assertFalse(expr.matches(story("2", "bbc", "Climate talks"), fixedNowMs))
        assertFalse(expr.matches(story("3", "bbc", "New probe", topics = listOf("science")), fixedNowMs))
    }

    @Test fun quotedValuesWithSpacesAndEscapedQuotes() {
        val expr = parseOk("""source="BBC News" AND contains="artificial intelligence"""")
        val hit = story("1", "bbc", "Regulation of artificial intelligence advances")
        val miss = story("2", "bbc", "Artificial turf installed")
        assertTrue(expr.matches(hit, fixedNowMs))
        assertFalse(expr.matches(miss, fixedNowMs))

        val escaped = parseOk("""title="He said \"hello\""""")
        assertTrue(escaped.matches(story("3", "bbc", """He said "hello" today"""), fixedNowMs))
    }

    // --- Field predicates ---

    @Test fun sourceMatchesIdCatalogNameFeedDomainAndArticleDomain() {
        val bbcStory =
            story(
                id = "1",
                sourceId = "bbc",
                title = "Headline",
                url = "https://www.bbc.co.uk/news/world-123",
            )
        assertTrue(parseOk("source=bbc").matches(bbcStory, fixedNowMs))
        assertTrue(parseOk("""source="bbc news"""").matches(bbcStory, fixedNowMs))
        assertTrue(parseOk("source=bbc.co.uk").matches(bbcStory, fixedNowMs))
        assertFalse(parseOk("source=techcrunch").matches(bbcStory, fixedNowMs))
    }

    @Test fun topicMatchesCategorySlugLabelAndArticleTopics() {
        val techStory = story("1", "techcrunch", "Chip release")
        val generalistSci = story("2", "bbc", "New exoplanet", topics = listOf("science"))
        val usStory = story("3", "npr", "Senate vote")

        assertTrue(parseOk("topic=tech").matches(techStory, fixedNowMs))
        assertTrue(parseOk("topic=technology").matches(techStory, fixedNowMs))
        assertTrue(parseOk("topic=science").matches(generalistSci, fixedNowMs))
        assertTrue(parseOk("topic=world").matches(generalistSci, fixedNowMs))
        assertTrue(parseOk("topic=us").matches(usStory, fixedNowMs))
        assertFalse(parseOk("topic=us").matches(techStory, fixedNowMs))
        assertFalse(parseOk("topic=tech").matches(usStory, fixedNowMs))
    }

    @Test fun containsAndBareTermMatchHeadlineSummaryKeywordsMemberTitlesAndSnippet() {
        val secondArticle =
            FeedArticle(
                url = "https://guardian.example/2",
                sourceId = "guardian",
                title = "Follow-up on fusion breakthrough",
                publishedAtMillis = fixedNowMs,
                serverStoryId = "s1",
            )
        val s =
            story(
                id = "s1",
                sourceId = "bbc",
                title = "Energy research milestone",
                oneLiner = "Researchers sustained plasma containment for ten minutes.",
                keywords = listOf("tokamak"),
                extraArticles = listOf(secondArticle),
            )
        val extras = mapOf(s.representative.url to ArticleExtra(snippet = "superconducting magnet array"))

        assertTrue(parseOk("contains=milestone").matches(s, fixedNowMs, extras))
        assertTrue(parseOk("contains=plasma").matches(s, fixedNowMs, extras))
        assertTrue(parseOk("contains=tokamak").matches(s, fixedNowMs, extras))
        assertTrue(parseOk("contains=fusion").matches(s, fixedNowMs, extras))
        assertTrue(parseOk("contains=superconducting").matches(s, fixedNowMs, extras))
        assertTrue(parseOk(""""plasma containment"""").matches(s, fixedNowMs, extras))
        assertFalse(parseOk("contains=submarine").matches(s, fixedNowMs, extras))
    }

    @Test fun titleMatchesOnlyHeadlineAndArticleTitlesNotSummary() {
        val s =
            story(
                id = "s1",
                sourceId = "bbc",
                title = "Transit budget approved",
                oneLiner = "Subway expansion starts next spring.",
            )
        assertTrue(parseOk("title=transit").matches(s, fixedNowMs))
        assertFalse(parseOk("title=subway").matches(s, fixedNowMs))
    }

    @Test fun authorMatchesExtractedBylineWhenPresent() {
        val s = story("s1", "techcrunch", "Chip benchmark")
        val extras = mapOf(s.representative.url to ArticleExtra(byline = "By Ada Lovelace"))

        assertTrue(parseOk("""author="Ada Lovelace"""").matches(s, fixedNowMs, extras))
        assertTrue(parseOk("author=lovelace").matches(s, fixedNowMs, extras))
        assertFalse(parseOk("author=turing").matches(s, fixedNowMs, extras))
        assertFalse(parseOk("author=lovelace").matches(s, fixedNowMs, emptyMap()))
    }

    @Test fun locationMatchesCatalogRegionAndUsNationalOutlets() {
        val laStory = story("1", "latimes", "LA Metro update")
        val usStory = story("2", "npr", "Federal reserve meeting")
        val worldStory = story("3", "bbc", "UK parliament vote")

        assertTrue(parseOk("""location="Los Angeles"""").matches(laStory, fixedNowMs))
        assertTrue(parseOk("location=California").matches(laStory, fixedNowMs))
        assertTrue(parseOk("""location="United States"""").matches(laStory, fixedNowMs))
        assertTrue(parseOk("location=US").matches(usStory, fixedNowMs))
        assertTrue(parseOk("""location="United States"""").matches(usStory, fixedNowMs))
        assertFalse(parseOk("location=California").matches(worldStory, fixedNowMs))
    }

    @Test fun langMatchesPrimarySubtagAndExactRegionalSubtag() {
        val enUs = story("1", "npr", "US news", language = "en-US")
        val enGb = story("2", "bbc", "UK news", language = "en-GB")
        val deStory = story("3", "spiegel", "Nachrichten", language = "de")

        assertTrue(parseOk("lang=en").matches(enUs, fixedNowMs))
        assertTrue(parseOk("lang=en").matches(enGb, fixedNowMs))
        assertTrue(parseOk("lang=en-US").matches(enUs, fixedNowMs))
        assertFalse(parseOk("lang=en-US").matches(enGb, fixedNowMs))
        assertTrue(parseOk("language=de").matches(deStory, fixedNowMs))
        assertFalse(parseOk("lang=fr").matches(deStory, fixedNowMs))
    }

    @Test fun dateAfterBeforePredicatesEvaluateUtcDayBoundsDeterministically() {
        val dec20 = story("1", "bbc", "Dec 20", publishedIso = "2026-12-20T15:30:00Z")
        val dec25 = story("2", "bbc", "Dec 25", publishedIso = "2026-12-25T00:00:00Z")
        val dec27 = story("3", "bbc", "Dec 27", publishedIso = "2026-12-27T11:00:00Z")
        val unstamped = story("4", "bbc", "No date", publishedIso = null)

        assertTrue(parseOk("date=2026-12-20").matches(dec20, fixedNowMs))
        assertFalse(parseOk("date=2026-12-20").matches(dec25, fixedNowMs))

        assertTrue(parseOk("date>=2026-12-25").matches(dec25, fixedNowMs))
        assertTrue(parseOk("date>=2026-12-25").matches(dec27, fixedNowMs))
        assertFalse(parseOk("date>=2026-12-25").matches(dec20, fixedNowMs))

        assertTrue(parseOk("date<=2026-12-25").matches(dec20, fixedNowMs))
        assertTrue(parseOk("date<=2026-12-25").matches(dec25, fixedNowMs))
        assertFalse(parseOk("date<=2026-12-25").matches(dec27, fixedNowMs))

        assertTrue(parseOk("date>2026-12-25").matches(dec27, fixedNowMs))
        assertFalse(parseOk("date>2026-12-25").matches(dec25, fixedNowMs))

        assertTrue(parseOk("date<2026-12-25").matches(dec20, fixedNowMs))
        assertFalse(parseOk("date<2026-12-25").matches(dec25, fixedNowMs))

        assertTrue(parseOk("after=2026-12-25").matches(dec25, fixedNowMs))
        assertTrue(parseOk("after=2026-12-25").matches(dec27, fixedNowMs))
        assertFalse(parseOk("after=2026-12-25").matches(dec20, fixedNowMs))

        assertTrue(parseOk("before=2026-12-25").matches(dec20, fixedNowMs))
        assertFalse(parseOk("before=2026-12-25").matches(dec25, fixedNowMs))

        assertFalse(parseOk("date>=2026-01-01").matches(unstamped, fixedNowMs))
        assertFalse(parseOk("before=2026-12-31").matches(unstamped, fixedNowMs))
    }

    @Test fun agePredicatesEvaluateAgainstInjectedNowEpochMs() {
        val threeHoursAgo = story("1", "bbc", "Recent", publishedIso = "2026-12-27T09:00:00Z")
        val twoDaysAgo = story("2", "bbc", "Two days", publishedIso = "2026-12-25T12:00:00Z")
        val tenDaysAgo = story("3", "bbc", "Old", publishedIso = "2026-12-17T12:00:00Z")
        val unstamped = story("4", "bbc", "Unstamped", publishedIso = null)

        val within24h = parseOk("age<=24h")
        assertTrue(within24h.matches(threeHoursAgo, fixedNowMs))
        assertFalse(within24h.matches(twoDaysAgo, fixedNowMs))
        assertFalse(within24h.matches(unstamped, fixedNowMs))

        val within7d = parseOk("age<=7d")
        assertTrue(within7d.matches(threeHoursAgo, fixedNowMs))
        assertTrue(within7d.matches(twoDaysAgo, fixedNowMs))
        assertFalse(within7d.matches(tenDaysAgo, fixedNowMs))

        assertTrue(parseOk("age>24h").matches(twoDaysAgo, fixedNowMs))
        assertFalse(parseOk("age>24h").matches(threeHoursAgo, fixedNowMs))
        val oneHourAgo = story("5", "bbc", "1h", publishedIso = "2026-12-27T11:00:00Z")
        assertTrue(parseOk("age<180m").matches(oneHourAgo, fixedNowMs))
        assertTrue(parseOk("age<=2w").matches(tenDaysAgo, fixedNowMs))
    }

    // --- Invalid syntax & actionable error diagnostics ---

    @Test fun syntaxErrorsReturnActionableMessagesAndOffsets() {
        assertEquals(0, parseErr("").offset)
        assertEquals(0, parseErr("   ").offset)
        assertTrue(parseErr("""source="New York""").message.contains("quote", ignoreCase = true))
        assertEquals(7, parseErr("""source="New York""").offset)
        assertTrue(parseErr("(source=bbc OR topic=tech").message.contains("')'"))
        assertTrue(parseErr("source=bbc)").message.contains("')'"))
        assertEquals(10, parseErr("source=bbc)").offset)
        assertTrue(parseErr("()").message.contains("Empty", ignoreCase = true))
        assertTrue(parseErr("AND source=bbc").message.contains("AND"))
        assertTrue(parseErr("source=bbc OR").message.contains("OR"))
        assertTrue(parseErr("source=bbc AND OR topic=tech").message.contains("AND"))
        assertTrue(parseErr("NOT").message.contains("NOT"))
        assertTrue(parseErr("source=bbc -").message.contains("-"))
        assertTrue(parseErr("=bbc").message.contains("field", ignoreCase = true))
        assertTrue(parseErr("unknown=foo").message.contains("Unknown field"))
        assertTrue(parseErr("source=").message.contains("Expected value"))
        assertTrue(parseErr("source= AND topic=tech").message.contains("Expected value"))
        assertTrue(parseErr("source>=bbc").message.contains("only supports '='"))
        assertTrue(parseErr("after>2026-12-01").message.contains("only supports '='"))
        assertTrue(parseErr("date=2026-02-30").message.contains("Invalid date"))
        assertTrue(parseErr("date=yesterday").message.contains("Invalid date"))
        assertTrue(parseErr("age<=0h").message.contains("greater than zero"))
        assertTrue(parseErr("age<=abc").message.contains("Invalid age"))
        assertTrue(parseErr("""source=""""").message.contains("cannot be empty"))
    }

    // --- Query builder insertion helpers & codec ---

    @Test fun snippetAndFieldValueInsertionHelpersFormatCleanly() {
        assertEquals("source=", CuratedFeedQuery.insertSnippet("", "source="))
        assertEquals("source=bbc AND ", CuratedFeedQuery.insertSnippet("source=bbc", "AND"))
        assertEquals("source=bbc AND topic=", CuratedFeedQuery.insertSnippet("source=bbc AND", "topic="))
        assertEquals("(source=", CuratedFeedQuery.insertSnippet("(", "source="))

        assertEquals("""source="BBC News" """, CuratedFeedQuery.insertFieldValue("", "source", "BBC News"))
        assertEquals("""source="BBC News" """, CuratedFeedQuery.insertFieldValue("source=", "source", "BBC News"))
        assertEquals("topic=technology ", CuratedFeedQuery.insertFieldValue("topic=", "topic", "technology"))
        assertEquals(
            """source=npr topic=science """,
            CuratedFeedQuery.insertFieldValue("source=npr", "topic", "science"),
        )
    }

    @Test fun curatedFeedCodecRoundTripsAndRecoversFromCorruption() {
        val feeds =
            listOf(
                CuratedFeed(id = "f1", name = "Tech", query = "topic=tech", createdAt = 100L),
                CuratedFeed(id = "f2", name = "World", query = "source=bbc OR source=npr", createdAt = 200L),
            )
        val encoded = CuratedFeedCodec.encode(feeds)
        assertEquals(feeds, CuratedFeedCodec.decode(encoded))
        assertEquals(emptyList(), CuratedFeedCodec.decode(null))
        assertEquals(emptyList(), CuratedFeedCodec.decode(""))
        assertEquals(emptyList(), CuratedFeedCodec.decode("{not valid json"))
    }
}
