package com.vayunmathur.news.domain

/**
 * Client-side topic relevance guard for the Science tab.
 *
 * The server classifies headline topics (`science`, `technology`,
 * `entertainment`) before publishing the static feed. This pure guard
 * prevents entertainment, music, celebrity, or sports false positives
 * (for example, "Frank Ocean drops surprise new music album" matching
 * an ambiguous "ocean" keyword) from surfacing under Science even when
 * reading an older cached feed snapshot.
 */
object TopicRelevance {
    /**
     * Returns true when a generalist outlet's headline/topics indicate
     * entertainment, music, celebrity, or sports rather than Science.
     */
    fun isScienceFalsePositive(
        title: String,
        topics: List<String>,
    ): Boolean {
        if ("entertainment" in topics) return true
        val tokens = tokenise(title)
        if (tokens.isEmpty()) return false
        return tokens.any { it in NON_SCIENCE_WORDS } ||
            NON_SCIENCE_PHRASES.any { hasPhrase(tokens, it) }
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

    private val NON_SCIENCE_WORDS =
        setOf(
            "album",
            "albums",
            "astrology",
            "band",
            "bands",
            "beyonce",
            "billboard",
            "bollywood",
            "celebrities",
            "celebrity",
            "cinema",
            "coachella",
            "concert",
            "concerts",
            "emmy",
            "emmys",
            "fifa",
            "glastonbury",
            "grammy",
            "grammys",
            "hollywood",
            "horoscope",
            "kardashian",
            "lyric",
            "lyrics",
            "mixtape",
            "mlb",
            "movie",
            "movies",
            "music",
            "musical",
            "musician",
            "nba",
            "nfl",
            "nhl",
            "oscar",
            "oscars",
            "playoff",
            "playoffs",
            "playlist",
            "premiere",
            "premieres",
            "quarterback",
            "rapper",
            "rappers",
            "sequel",
            "sequels",
            "showbiz",
            "singer",
            "singers",
            "sitcom",
            "song",
            "songs",
            "songwriter",
            "soundtrack",
            "spotify",
            "superbowl",
            "touchdown",
            "trailer",
            "trailers",
            "vinyl",
            "zodiac",
        )

    private val NON_SCIENCE_PHRASES =
        listOf(
            listOf("billy", "ocean"),
            listOf("box", "office"),
            listOf("bruno", "mars"),
            listOf("champions", "league"),
            listOf("frank", "ocean"),
            listOf("hip", "hop"),
            listOf("music", "video"),
            listOf("new", "music"),
            listOf("ocean's", "eleven"),
            listOf("oceans", "eleven"),
            listOf("pop", "star"),
            listOf("premier", "league"),
            listOf("reality", "tv"),
            listOf("record", "label"),
            listOf("red", "carpet"),
            listOf("satellite", "radio"),
            listOf("satellite", "tv"),
            listOf("super", "bowl"),
            listOf("taylor", "swift"),
            listOf("world", "cup"),
            listOf("world", "series"),
            listOf("world", "tour"),
        )
}
