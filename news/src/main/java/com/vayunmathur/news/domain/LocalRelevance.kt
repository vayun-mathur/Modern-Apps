package com.vayunmathur.news.domain

/**
 * Geographic relevance scoring and syndicated-wire filtering for the Local tab.
 *
 * Metro newspapers (such as The Seattle Times or Los Angeles Times) carry
 * syndicated national and international wire stories alongside genuine local
 * reporting. [LocalRelevance] evaluates each story's headline, summary,
 * keywords, and URL section path against the user's chosen Local location so
 * world wire stories are excluded or demoted while genuine city/metro/state
 * reporting rises to the top.
 */
object LocalRelevance {
    /** Score multiplier for stories with a direct geographic or local-section match. */
    const val DIRECT_LOCAL_MULTIPLIER = 3.0

    /** Score multiplier for stories with local civic/transit signals. */
    const val CIVIC_LOCAL_MULTIPLIER = 1.5

    /** Score multiplier for neutral stories with no explicit local mention. */
    const val NEUTRAL_MULTIPLIER = 0.5

    /** Score multiplier for non-local wire stories if passed un-filtered to ranking. */
    const val NON_LOCAL_WIRE_MULTIPLIER = 0.05

    private const val MIN_NON_LOCAL_SOURCES_FOR_WIRE = 2

    /** True when [url] sits under an explicit world/national/wire section path. */
    fun isNonLocalSectionUrl(url: String): Boolean = urlPathSegments(url).any { it in NON_LOCAL_URL_SEGMENTS }

    /** True when [url] sits under an explicit local/metro/transit section path. */
    fun isLocalSectionUrl(url: String): Boolean = urlPathSegments(url).any { it in LOCAL_URL_SEGMENTS }

    /**
     * Strips trailing publisher attribution (`— The Seattle Times`, `- KOMO News`,
     * `| Seattle Times`) so a local outlet's own city-bearing name does not create
     * a false geographic match on a syndicated world wire headline.
     */
    fun stripPublisherSuffix(title: String): String {
        val trimmed = title.trim()
        for (sep in PUBLISHER_SEPARATORS) {
            val idx = trimmed.lastIndexOf(sep)
            if (idx <= 0) continue
            val head = trimmed.substring(0, idx).trim()
            val tail = trimmed.substring(idx + sep.length)
            val tailWords = tokenise(tail)
            if (head.isNotEmpty() && tailWords.size in 1..5 && tailWords.any { it in OUTLET_SUFFIX_WORDS }) {
                return head
            }
        }
        return trimmed
    }

    /**
     * Geographic relevance score for one article against [location]:
     * positive = genuine local signal, zero = neutral, negative = syndicated
     * world/national wire with no local geographic connection.
     */
    fun relevanceScore(
        title: String,
        summary: String?,
        url: String,
        location: String?,
        keywords: List<String> = emptyList(),
    ): Int {
        val geoPhrases = geoPhrasesFor(location)
        if (geoPhrases.isEmpty()) return 0
        val titleTokens = tokenise(stripPublisherSuffix(title))
        val geoScore = directGeoScore(titleTokens, summary, url, keywords, geoPhrases)
        val hasDirectGeo = geoScore > 0
        var score = geoScore
        if (isLocalSectionUrl(url)) score += 5
        if (hasCivicSignal(titleTokens)) score += 3
        if (!hasDirectGeo) score -= nonLocalWirePenalty(titleTokens, url)
        return score
    }

    private fun directGeoScore(
        titleTokens: List<String>,
        summary: String?,
        url: String,
        keywords: List<String>,
        geoPhrases: List<List<String>>,
    ): Int {
        val summaryTokens = if (summary.isNullOrBlank()) emptyList() else tokenise(summary)
        val urlTokens = urlPathSegments(url).flatMap { tokenise(it) }
        val keywordTokens = keywords.flatMap { tokenise(it) }
        var score = 0
        if (matchesAnyPhrase(titleTokens, geoPhrases)) score += 10
        if (matchesAnyPhrase(summaryTokens, geoPhrases) || matchesAnyPhrase(keywordTokens, geoPhrases)) score += 6
        if (matchesAnyPhrase(urlTokens, geoPhrases)) score += 6
        return score
    }

    private fun nonLocalWirePenalty(
        titleTokens: List<String>,
        url: String,
    ): Int {
        var penalty = 0
        if (isNonLocalSectionUrl(url)) penalty += 10
        if (hasWireSignal(titleTokens)) penalty += 8
        return penalty
    }

    /** Geographic relevance score for a grouped [story] against [location]. */
    fun relevanceScore(
        story: Story,
        location: String?,
    ): Int {
        val rep = story.representative
        return relevanceScore(
            title = story.title,
            summary = story.oneLiner,
            url = rep.url,
            location = location,
            keywords = rep.keywords,
        )
    }

    /**
     * Whether a single local-outlet article is an un-localized world/national
     * wire piece that should be excluded from the Local tab and Local search.
     */
    fun isExcludedArticleAsNonLocalWire(
        title: String,
        url: String,
        location: String?,
        summary: String? = null,
        keywords: List<String> = emptyList(),
    ): Boolean = relevanceScore(title, summary, url, location, keywords) < 0

    /**
     * Whether [story] (whose representative is a local outlet) should be excluded
     * from the Local tab as a syndicated non-local wire story.
     *
     * Excludes stories with negative geographic relevance (explicit non-local
     * section URL or international/world wire headline with zero local mention)
     * as well as multi-outlet national/world stories carried by 2+ non-local
     * sources that make no local geographic mention.
     */
    fun isExcludedAsNonLocalWire(
        story: Story,
        location: String?,
        localSourceIds: Set<String>,
    ): Boolean {
        val score = relevanceScore(story, location)
        if (score < 0) return true
        if (score == 0 && story.sourceCount > MIN_NON_LOCAL_SOURCES_FOR_WIRE) {
            val nonLocalSources = story.sources.count { it !in localSourceIds }
            if (nonLocalSources >= MIN_NON_LOCAL_SOURCES_FOR_WIRE) return true
        }
        return false
    }

    /** Ranking multiplier applied to [story] inside the Local tab for [location]. */
    fun rankMultiplier(
        story: Story,
        location: String?,
    ): Double {
        val score = relevanceScore(story, location)
        return when {
            score >= 5 -> DIRECT_LOCAL_MULTIPLIER
            score > 0 -> CIVIC_LOCAL_MULTIPLIER
            score == 0 -> NEUTRAL_MULTIPLIER
            else -> NON_LOCAL_WIRE_MULTIPLIER
        }
    }

    private fun hasCivicSignal(tokens: List<String>): Boolean =
        tokens.any { it in LOCAL_CIVIC_WORDS } || LOCAL_CIVIC_PHRASES.any { hasPhrase(tokens, it) }

    private fun hasWireSignal(tokens: List<String>): Boolean =
        tokens.any { it in INTERNATIONAL_WIRE_WORDS } ||
            INTERNATIONAL_WIRE_PHRASES.any { hasPhrase(tokens, it) }

    private fun geoPhrasesFor(location: String?): List<List<String>> {
        if (location.isNullOrBlank()) return emptyList()
        val parts =
            location
                .split(',')
                .map { tokenise(it).joinToString(" ") }
                .filter { it.isNotEmpty() }
        if (parts.isEmpty()) return emptyList()
        val specific = if (parts.size > 1) parts.dropLast(1) else parts
        val hasCityComponent = specific.size > 1
        val phrases = ArrayList<List<String>>()
        for ((index, part) in specific.withIndex()) {
            // Avoid confusing Washington, D.C. wire datelines with Washington state
            // when the user chose a specific city like Seattle, Washington.
            if (part == "washington" && hasCityComponent && index > 0) {
                phrases.add(listOf("washington", "state"))
            } else {
                val toks = tokenise(part)
                if (toks.isNotEmpty()) phrases.add(toks)
            }
            for (alias in REGIONAL_ALIASES[part].orEmpty()) {
                val aliasToks = tokenise(alias)
                if (aliasToks.isNotEmpty()) phrases.add(aliasToks)
            }
        }
        return phrases
    }

    private fun matchesAnyPhrase(
        tokens: List<String>,
        phrases: List<List<String>>,
    ): Boolean = phrases.any { hasPhrase(tokens, it) }

    private fun hasPhrase(
        tokens: List<String>,
        phrase: List<String>,
    ): Boolean {
        if (phrase.isEmpty() || tokens.size < phrase.size) return false
        outer@ for (i in 0..(tokens.size - phrase.size)) {
            for (j in phrase.indices) {
                if (tokens[i + j] != phrase[j]) continue@outer
            }
            return true
        }
        return false
    }

    private fun urlPathSegments(url: String): List<String> {
        val noScheme = url.substringAfter("://", url)
        val pathStart = noScheme.indexOf('/')
        if (pathStart < 0) return emptyList()
        val rawPath = noScheme.substring(pathStart + 1).substringBefore('?').substringBefore('#')
        return rawPath
            .split('/')
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
    }

    private fun tokenise(text: String): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        for (ch in text) {
            if (ch.isLetterOrDigit() || ch == '\'' || ch == '-') {
                sb.append(ch.lowercaseChar())
            } else if (sb.isNotEmpty()) {
                val word = sb.toString().trim('\'', '-')
                if (word.length >= 2) out.add(word)
                sb.setLength(0)
            }
        }
        if (sb.isNotEmpty()) {
            val word = sb.toString().trim('\'', '-')
            if (word.length >= 2) out.add(word)
        }
        return out
    }

    private val PUBLISHER_SEPARATORS = listOf(" — ", " – ", " | ", " - ")

    private val OUTLET_SUFFIX_WORDS =
        setOf(
            "chronicle",
            "citizen",
            "daily",
            "echo",
            "gazette",
            "globe",
            "herald",
            "inquirer",
            "journal",
            "media",
            "monitor",
            "news",
            "observer",
            "post",
            "press",
            "public",
            "radio",
            "register",
            "standard",
            "star",
            "sun",
            "telegraph",
            "times",
            "tribune",
            "tv",
            "weekly",
        )

    private val NON_LOCAL_URL_SEGMENTS =
        setOf(
            "africa",
            "americas",
            "ap-news",
            "asia",
            "europe",
            "foreign",
            "global",
            "international",
            "middle-east",
            "nation",
            "nation-world",
            "national",
            "u-s-news",
            "us-news",
            "wire",
            "world",
            "world-news",
        )

    private val LOCAL_URL_SEGMENTS =
        setOf(
            "bay-area",
            "city",
            "commute",
            "local",
            "local-news",
            "metro",
            "neighborhoods",
            "nyc",
            "regional",
            "seattle-news",
            "transit",
            "transportation",
        )

    private val INTERNATIONAL_WIRE_WORDS =
        setOf(
            "airstrike",
            "airstrikes",
            "beijing",
            "brussels",
            "ceasefire",
            "china",
            "diplomats",
            "embassy",
            "eu",
            "gaza",
            "iran",
            "israel",
            "kremlin",
            "kyiv",
            "moscow",
            "nato",
            "parliament",
            "pentagon",
            "pyongyang",
            "russia",
            "tariffs",
            "tehran",
            "ukraine",
        )

    private val INTERNATIONAL_WIRE_PHRASES =
        listOf(
            listOf("european", "union"),
            listOf("foreign", "minister"),
            listOf("prime", "minister"),
            listOf("security", "council"),
            listOf("state", "department"),
            listOf("trade", "deal"),
            listOf("trade", "war"),
            listOf("united", "nations"),
            listOf("us", "congress"),
            listOf("white", "house"),
        )

    private val LOCAL_CIVIC_WORDS =
        setOf(
            "commuter",
            "county",
            "downtown",
            "ferries",
            "ferry",
            "mayor",
            "neighborhood",
            "neighbourhood",
            "precinct",
            "suburbs",
            "superintendent",
            "transit",
            "zoning",
        )

    private val LOCAL_CIVIC_PHRASES =
        listOf(
            listOf("bus", "route"),
            listOf("bus", "routes"),
            listOf("city", "council"),
            listOf("fire", "department"),
            listOf("housing", "authority"),
            listOf("light", "rail"),
            listOf("police", "chief"),
            listOf("port", "of"),
            listOf("school", "board"),
            listOf("school", "district"),
        )

    private val REGIONAL_ALIASES: Map<String, List<String>> =
        mapOf(
            "seattle" to
                listOf(
                    "king county",
                    "puget sound",
                    "sound transit",
                    "ballard",
                    "capitol hill",
                    "bellevue",
                    "tacoma",
                    "everett",
                    "seatac",
                    "sea-tac",
                    "pike place",
                    "wsdot",
                    "west seattle",
                    "fremont",
                    "queen anne",
                    "sodo",
                    "beacon hill",
                    "rainier",
                    "seahawks",
                    "mariners",
                    "kraken",
                    "sounders",
                    "kirkland",
                    "redmond",
                    "renton",
                    "shoreline",
                ),
            "washington" to listOf("olympia", "spokane", "puget sound", "wsdot", "king county", "pierce county"),
            "los angeles" to
                listOf(
                    "la metro",
                    "la",
                    "santa monica",
                    "pasadena",
                    "long beach",
                    "venice",
                    "glendale",
                    "burbank",
                    "inglewood",
                    "dodgers",
                    "lakers",
                    "socal",
                    "la county",
                ),
            "san francisco" to
                listOf(
                    "bay area",
                    "bart",
                    "muni",
                    "oakland",
                    "berkeley",
                    "san jose",
                    "golden gate",
                    "mission district",
                    "sfpd",
                    "caltrain",
                ),
            "new york city" to
                listOf("nyc", "manhattan", "brooklyn", "queens", "bronx", "staten island", "mta", "nypd"),
            "chicago" to
                listOf("cook county", "cta", "metra", "wicker park", "lincoln park", "hyde park", "evanston", "o'hare"),
            "boston" to listOf("mbta", "cambridge", "somerville", "dorchester", "back bay"),
            "dallas" to listOf("dfw", "fort worth", "dart", "arlington", "plano", "irving"),
            "houston" to listOf("harris county", "galveston", "katy", "sugar land", "astros", "texans"),
            "austin" to listOf("travis county", "capmetro", "round rock", "barton springs"),
            "london" to listOf("tfl", "westminster", "camden", "hackney", "croydon", "heathrow", "thames"),
            "manchester" to listOf("greater manchester", "salford", "trafford", "metrolink"),
            "vancouver" to listOf("translink", "burnaby", "surrey", "richmond"),
            "sydney" to listOf("nsw", "parramatta", "bondi"),
            "melbourne" to listOf("victoria", "yarra", "geelong"),
        )
}
