package com.vayunmathur.translate.domain

/**
 * Conservative, offline source-language detection for the Auto source option.
 *
 * NLLB always needs an explicit source language token: it cannot detect the
 * language itself. Until this existed, the Auto option silently used the
 * English token for every text, so a French sentence picked up with Auto was
 * translated as if it were English. This detector is the missing step: it
 * names the source language when the evidence in the text is strong, and
 * returns null when it is not — the caller then keeps its documented English
 * fallback rather than running with a guessed language.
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

    private val simplifiedHan = "们么这为国学汉语言车马龙书见门问时进远运达"
    private val traditionalHan = "們麼這為國學漢語言車馬龍書見門問時進遠運達"

    private val latinStopwords: Map<String, Set<String>> = mapOf(
        "en" to setOf(
            "the", "and", "is", "are", "you", "i", "am", "this", "that", "with",
            "for", "here", "world", "today",
        ),
        "fr" to setOf(
            "le", "la", "les", "de", "des", "et", "est", "je", "vous", "nous",
            "un", "une", "dans", "pour", "avec", "sur", "pas", "qui", "au", "aux",
        ),
        "es" to setOf(
            "el", "la", "los", "las", "de", "y", "es", "yo", "un", "una",
            "en", "para", "con", "por", "que", "estoy", "cómo", "estás",
        ),
        "de" to setOf(
            "der", "die", "das", "und", "ist", "ich", "sie", "wir", "ein", "eine",
            "in", "für", "mit", "von", "zu", "den", "nicht", "es", "wie", "geht",
        ),
        "it" to setOf(
            "il", "lo", "la", "i", "le", "di", "e", "io", "un", "una",
            "in", "per", "con", "che", "non", "sono", "questo", "è",
        ),
        "pt" to setOf(
            "o", "a", "os", "as", "de", "e", "eu", "um", "uma", "em",
            "para", "com", "por", "que", "não", "se", "estou", "isto", "é", "você",
        ),
    )

    /** Words that name their language almost on their own (greetings, thanks). */
    private val latinStrongWords: Map<String, Set<String>> = mapOf(
        "en" to setOf("hello", "thanks"),
        "fr" to setOf("bonjour", "merci"),
        "es" to setOf("hola", "gracias"),
        "de" to setOf("danke"),
        "it" to setOf("ciao", "grazie", "buongiorno"),
        "pt" to setOf("olá", "obrigado"),
    )

    private fun scriptOf(text: String): String? {
        var latin = 0
        val counts = linkedMapOf<String, Int>()
        fun bump(key: String) {
            counts[key] = (counts[key] ?: 0) + 1
        }
        for (ch in text) {
            when (ch) {
                in '\u3040'..'\u30FF' -> bump("ja")
                in '\u1100'..'\u11FF', in '\uAC00'..'\uD7A3' -> bump("ko")
                in '\u4E00'..'\u9FFF' -> bump("han")
                in '\u0590'..'\u05FF' -> bump("he")
                in '\u0370'..'\u03FF', in '\u1F00'..'\u1FFF' -> bump("el")
                in '\u0E00'..'\u0E7F' -> bump("th")
                in '\u0600'..'\u06FF', in '\u0750'..'\u077F',
                in '\uFB50'..'\uFDFF', in '\uFE70'..'\uFEFF' -> bump("arabic")
                in '\u0400'..'\u04FF' -> bump("cyrillic")
                in '\u0900'..'\u097F' -> bump("hi")
                in '\u0980'..'\u09FF' -> bump("bn")
                in '\u0B80'..'\u0BFF' -> bump("ta")
                in '\u0C00'..'\u0C7F' -> bump("te")
                in '\u0C80'..'\u0CFF' -> bump("kn")
                in '\u0D00'..'\u0D7F' -> bump("ml")
                in '\u0A80'..'\u0AFF' -> bump("gu")
                in '\u0A00'..'\u0A7F' -> bump("pa")
                in '\u0B00'..'\u0B7F' -> bump("or")
                in '\u0D80'..'\u0DFF' -> bump("si")
                in '\u0530'..'\u058F' -> bump("hy")
                in '\u10A0'..'\u10FF' -> bump("ka")
                in '\u1200'..'\u137F' -> bump("am")
                in '\u1780'..'\u17FF' -> bump("km")
                in '\u0E80'..'\u0EFF' -> bump("lo")
                in '\u1000'..'\u109F' -> bump("my")
                in '\u0F00'..'\u0FFF' -> bump("bo")
                else -> if (ch.isLetter()) latin++
            }
        }
        // Kana never occurs in Chinese, so any kana settles Japanese even
        // when the kanji around it (counted as Han) outnumber the kana —
        // picking only the single strongest script read kanji-heavy
        // Japanese as Chinese. The Han characters count toward the
        // Japanese total here: they are part of the same text, and the
        // Latin guard below still applies to that combined total.
        val kana = counts["ja"] ?: 0
        if (kana > 0) {
            if (kana + (counts["han"] ?: 0) < latin) return null
            return "ja"
        }
        val strongest = counts.maxByOrNull { it.value } ?: return null
        // A script quoted inside a mostly Latin text does not make the text
        // that language; the script must at least match the Latin letters.
        if (strongest.value < latin) return null
        return when (strongest.key) {
            "han" -> chineseOf(text)
            "arabic" -> arabicScriptOf(text)
            "cyrillic" -> cyrillicOf(text)
            else -> strongest.key
        }
    }

    private fun chineseOf(text: String): String {
        val simplified = text.count { it in simplifiedHan }
        val traditional = text.count { it in traditionalHan }
        return if (traditional > simplified) "zh-Hant" else "zh-Hans"
    }

    private fun arabicScriptOf(text: String): String = when {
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

    private fun latinOf(text: String): String? {
        val lower = text.lowercase()
        // Letters that settle their language before any word voting.
        if ('đ' in lower || 'ơ' in lower || 'ư' in lower) return "vi"
        if ('ı' in lower || 'ş' in lower || 'ğ' in lower) return "tr"
        val scores = HashMap<String, Int>()
        fun vote(code: String, points: Int) {
            scores[code] = (scores[code] ?: 0) + points
        }
        if ('ñ' in lower || '¿' in lower || '¡' in lower) vote("es", STRONG_SCORE)
        if ('ã' in lower || 'õ' in lower) vote("pt", STRONG_SCORE)
        if ('ß' in lower) vote("de", STRONG_SCORE)
        val words = lower.split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }
        for (word in words) {
            for ((code, stopwords) in latinStopwords) {
                if (word in stopwords) vote(code, 1)
            }
            for ((code, strong) in latinStrongWords) {
                if (word in strong) vote(code, STRONG_SCORE)
            }
        }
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
