package com.vayunmathur.translate.domain

/**
 * Conservative, offline source-language detection for the Auto source option.
 *
 * NLLB always needs an explicit source language token: it cannot detect the
 * language itself. This detector names the source language when the evidence
 * in the text is strong, and returns null when it is not — the caller then
 * keeps its documented English fallback rather than running with a guessed
 * language.
 *
 * Evidence, in order:
 *  - a writing system that maps to one language, or to a small family the
 *    letters themselves can split (kana → Japanese, Hangul → Korean,
 *    Ukrainian-only Cyrillic letters → Ukrainian, and so on);
 *  - for Latin-script text, a stopword vote between the major Latin-script
 *    languages: the winner must score at least [MIN_LATIN_SCORE] and beat
 *    every other candidate, so one shared word ("de", "la", …) never decides
 *    a text on its own. Distinctive letters (¿, ¡, ñ, ã, õ, ß) vote too.
 *
 * Only codes from [Languages.ALL] are returned, so the result can go straight
 * to `Languages.byCode(...).flores` for the NLLB source token.
 */
object LanguageDetection {
    /** How strongly a distinctive greeting ("bonjour", "hola", …) votes. */
    private const val STRONG_SCORE = 2

    /** Minimum winning score before a Latin-script vote is trusted. */
    private const val MIN_LATIN_SCORE = 2

    private const val SIMPLIFIED_HAN = "们么这为国学汉语言车马龙书见门问时进远运达"
    private const val TRADITIONAL_HAN = "們麼這為國學漢語言車馬龍書見門問時進遠運達"

    private val NON_LATIN_WORD_RE = Regex("[^\\p{L}]+")

    private val SCRIPT_RANGES: List<Pair<CharRange, String>> =
        listOf(
            ('\u3040'..'\u30FF') to "ja",
            ('\u1100'..'\u11FF') to "ko",
            ('\uAC00'..'\uD7A3') to "ko",
            ('\u4E00'..'\u9FFF') to "han",
            ('\u0590'..'\u05FF') to "he",
            ('\u0370'..'\u03FF') to "el",
            ('\u1F00'..'\u1FFF') to "el",
            ('\u0E00'..'\u0E7F') to "th",
            ('\u0600'..'\u06FF') to "arabic",
            ('\u0750'..'\u077F') to "arabic",
            ('\uFB50'..'\uFDFF') to "arabic",
            ('\uFE70'..'\uFEFF') to "arabic",
            ('\u0400'..'\u04FF') to "cyrillic",
            ('\u0900'..'\u097F') to "hi",
            ('\u0980'..'\u09FF') to "bn",
            ('\u0B80'..'\u0BFF') to "ta",
            ('\u0C00'..'\u0C7F') to "te",
            ('\u0C80'..'\u0CFF') to "kn",
            ('\u0D00'..'\u0D7F') to "ml",
            ('\u0A80'..'\u0AFF') to "gu",
            ('\u0A00'..'\u0A7F') to "pa",
            ('\u0B00'..'\u0B7F') to "or",
            ('\u0D80'..'\u0DFF') to "si",
            ('\u0530'..'\u058F') to "hy",
            ('\u10A0'..'\u10FF') to "ka",
            ('\u1200'..'\u137F') to "am",
            ('\u1780'..'\u17FF') to "km",
            ('\u0E80'..'\u0EFF') to "lo",
            ('\u1000'..'\u109F') to "my",
            ('\u0F00'..'\u0FFF') to "bo",
        )

    private val latinStopwords: Map<String, Set<String>> =
        mapOf(
            "en" to
                setOf(
                    "the",
                    "and",
                    "is",
                    "are",
                    "you",
                    "i",
                    "am",
                    "this",
                    "that",
                    "with",
                    "for",
                    "here",
                    "world",
                    "today",
                ),
            "fr" to
                setOf(
                    "le",
                    "la",
                    "les",
                    "de",
                    "des",
                    "et",
                    "est",
                    "je",
                    "vous",
                    "nous",
                    "un",
                    "une",
                    "dans",
                    "pour",
                    "avec",
                    "sur",
                    "pas",
                    "qui",
                    "au",
                    "aux",
                ),
            "es" to
                setOf(
                    "el",
                    "la",
                    "los",
                    "las",
                    "de",
                    "y",
                    "es",
                    "yo",
                    "un",
                    "una",
                    "en",
                    "para",
                    "con",
                    "por",
                    "que",
                    "estoy",
                    "cómo",
                    "estás",
                ),
            "de" to
                setOf(
                    "der",
                    "die",
                    "das",
                    "und",
                    "ist",
                    "ich",
                    "sie",
                    "wir",
                    "ein",
                    "eine",
                    "in",
                    "für",
                    "mit",
                    "von",
                    "zu",
                    "den",
                    "nicht",
                    "es",
                    "wie",
                    "geht",
                ),
            "it" to
                setOf(
                    "il",
                    "lo",
                    "la",
                    "i",
                    "le",
                    "di",
                    "e",
                    "io",
                    "un",
                    "una",
                    "in",
                    "per",
                    "con",
                    "che",
                    "non",
                    "sono",
                    "questo",
                    "è",
                ),
            "pt" to
                setOf(
                    "o",
                    "a",
                    "os",
                    "as",
                    "de",
                    "e",
                    "eu",
                    "um",
                    "uma",
                    "em",
                    "para",
                    "com",
                    "por",
                    "que",
                    "não",
                    "se",
                    "estou",
                    "isto",
                    "é",
                    "você",
                ),
        )

    /** Words that name their language almost on their own (greetings, thanks). */
    private val latinStrongWords: Map<String, Set<String>> =
        mapOf(
            "en" to setOf("hello", "thanks"),
            "fr" to setOf("bonjour", "merci"),
            "es" to setOf("hola", "gracias"),
            "de" to setOf("danke"),
            "it" to setOf("ciao", "grazie", "buongiorno"),
            "pt" to setOf("olá", "obrigado"),
        )

    private val latinDistinctiveChars: List<Pair<String, String>> =
        listOf(
            "ñ¿¡" to "es",
            "ãõ" to "pt",
            "ß" to "de",
        )

    private fun scriptKeyOf(ch: Char): String? = SCRIPT_RANGES.firstOrNull { (range, _) -> ch in range }?.second

    private fun scriptOf(text: String): String? {
        var latin = 0
        val counts = linkedMapOf<String, Int>()
        for (ch in text) {
            val key = scriptKeyOf(ch)
            if (key != null) {
                counts[key] = (counts[key] ?: 0) + 1
            } else if (ch.isLetter()) {
                latin++
            }
        }
        // Kana never occurs in Chinese, so any kana settles Japanese even when
        // surrounding kanji (counted as Han) outnumber the kana.
        val kana = counts["ja"] ?: 0
        if (kana > 0) {
            return if (kana + (counts["han"] ?: 0) < latin) null else "ja"
        }
        val strongest = counts.maxByOrNull { it.value } ?: return null
        // A script quoted inside mostly Latin text does not make the text that language.
        if (strongest.value < latin) return null
        return resolveScriptFamily(strongest.key, text)
    }

    private fun resolveScriptFamily(
        key: String,
        text: String,
    ): String =
        when (key) {
            "han" -> chineseOf(text)
            "arabic" -> arabicScriptOf(text)
            "cyrillic" -> cyrillicOf(text)
            else -> key
        }

    private fun chineseOf(text: String): String {
        val simplified = text.count { it in SIMPLIFIED_HAN }
        val traditional = text.count { it in TRADITIONAL_HAN }
        return if (traditional > simplified) "zh-Hant" else "zh-Hans"
    }

    private fun arabicScriptOf(text: String): String =
        when {
            text.any { it in "ٹڈڑے" } -> "ur"
            text.any { it in "پچگژ" || it == '\u06CC' || it == '\u06A9' } -> "fa"
            else -> "ar"
        }

    private fun cyrillicOf(text: String): String {
        val lower = text.lowercase()
        return when {
            'ў' in lower -> "be"
            'ѓ' in lower || 'ѕ' in lower -> "mk"
            'ђ' in lower || 'ћ' in lower -> "sr"
            'ї' in lower || 'є' in lower || 'ґ' in lower || 'і' in lower -> "uk"
            else -> "ru"
        }
    }

    private fun exclusiveLatinLanguage(lower: String): String? =
        when {
            lower.any { it in "đơư" } -> "vi"
            lower.any { it in "ışğ" } -> "tr"
            else -> null
        }

    private fun scoreDistinctiveChars(
        lower: String,
        scores: MutableMap<String, Int>,
    ) {
        for ((chars, code) in latinDistinctiveChars) {
            if (lower.any { it in chars }) {
                scores[code] = (scores[code] ?: 0) + STRONG_SCORE
            }
        }
    }

    private fun scoreLatinWords(
        lower: String,
        scores: MutableMap<String, Int>,
    ) {
        val words = lower.split(NON_LATIN_WORD_RE).filter { it.isNotEmpty() }
        for (word in words) {
            voteMatches(word, latinStopwords, 1, scores)
            voteMatches(word, latinStrongWords, STRONG_SCORE, scores)
        }
    }

    private fun voteMatches(
        word: String,
        table: Map<String, Set<String>>,
        points: Int,
        scores: MutableMap<String, Int>,
    ) {
        for ((code, words) in table) {
            if (word in words) scores[code] = (scores[code] ?: 0) + points
        }
    }

    private fun latinOf(text: String): String? {
        val lower = text.lowercase()
        exclusiveLatinLanguage(lower)?.let { return it }
        val scores = HashMap<String, Int>()
        scoreDistinctiveChars(lower, scores)
        scoreLatinWords(lower, scores)
        val ranked = scores.entries.sortedByDescending { it.value }
        val winner = ranked.firstOrNull() ?: return null
        val runnerUp = ranked.getOrNull(1)?.value ?: 0
        if (winner.value < MIN_LATIN_SCORE || winner.value <= runnerUp) return null
        return winner.key
    }

    /** Entry point used by the top-level [detectLanguageCode]. */
    fun detect(text: String): String? {
        if (text.isBlank()) return null
        return scriptOf(text) ?: latinOf(text)
    }
}

/**
 * Best-effort language code (a [Languages] code, e.g. `fr`, `zh-Hans`) for
 * [text], or null when the text carries no evidence this detector trusts.
 * See [LanguageDetection] for what counts as evidence.
 */
fun detectLanguageCode(text: String): String? = LanguageDetection.detect(text)
