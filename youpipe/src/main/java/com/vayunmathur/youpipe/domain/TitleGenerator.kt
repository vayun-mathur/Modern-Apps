package com.vayunmathur.youpipe.domain

/**
 * Generates a replacement title for a likely-clickbait video with the
 * trained statistical models — no language model. Candidates are composed
 * from the video's own material (chapter titles, the first content
 * sentence, and keyphrases extracted from the transcript and scored by the
 * trained DeArrow log-odds table), then the trained title ranker picks the
 * candidate most like a DeArrow replacement. The generated title is only
 * used when it out-scores the original; otherwise the caller keeps the
 * honest chapter/sentence fallback or the original.
 */
object TitleGenerator {

    private val sentenceSplit = Regex("""(?<=[.!?])\s+""")

    /** Keyphrases of the content ranges, best first (trained log-odds x frequency). */
    internal fun keyphrases(models: TrainedModels, cues: List<TranscriptCue>, limit: Int = 6): List<String> {
        val counts = mutableMapOf<String, Int>()
        val tokenized = cues.map { TrainedModels.tokenize(it.text) }
        for (tokens in tokenized) {
            for (i in tokens.indices) {
                counts[tokens[i]] = (counts[tokens[i]] ?: 0) + 1
                if (i + 1 < tokens.size) {
                    val bigram = "${tokens[i]} ${tokens[i + 1]}"
                    counts[bigram] = (counts[bigram] ?: 0) + 1
                }
            }
        }
        return counts.entries
            .filter { it.value >= 2 }
            .map { (phrase, count) -> phrase to models.keyphraseScore(phrase) * count }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    private fun titleCase(phrase: String): String =
        phrase.split(" ").joinToString(" ") { word ->
            word.replaceFirstChar { if (it.isLowerCase()) it.uppercase() else it.toString() }
        }

    /** Every candidate title for a video, most promising first. */
    fun candidates(
        models: TrainedModels,
        chapters: List<Pair<Int, String>>,
        cues: List<TranscriptCue>,
        segments: List<AiSegment>,
        durationMs: Long,
    ): List<String> {
        val result = mutableListOf<String>()
        for ((timeMs, title) in chapters) {
            if (segments.any { timeMs.toLong() in it.startMs until it.endMs }) continue
            clean(title)?.let { result += it }
        }
        val phrases = keyphrases(models, cues)
        if (phrases.size >= 2) {
            clean("${titleCase(phrases[0])}: ${titleCase(phrases[1])}")?.let { result += it }
        }
        phrases.firstOrNull()?.let { clean(titleCase(it))?.let { composed -> result += composed } }
        val firstContentStart = ClickbaitAnalyzer.contentRanges(segments, durationMs).firstOrNull()?.first ?: 0L
        val sentence = cues
            .filter { it.startMs >= firstContentStart }
            .joinToString(" ") { it.text }
            .split(sentenceSplit)
            .firstOrNull()
        sentence?.let { clean(it)?.let { cleaned -> result += cleaned } }
        return result.distinct()
    }

    /**
     * The generated title, or null when no candidate beats the original —
     * generation never forces a worse title onto a video.
     */
    fun generate(
        models: TrainedModels,
        originalTitle: String,
        chapters: List<Pair<Int, String>>,
        cues: List<TranscriptCue>,
        segments: List<AiSegment>,
        durationMs: Long,
    ): String? {
        val options = candidates(models, chapters, cues, segments, durationMs)
        if (options.isEmpty()) return null
        val originalScore = models.titleScore(originalTitle)
        return options.maxByOrNull { models.titleScore(it) }
            ?.takeIf { models.titleScore(it) > originalScore }
    }

    private fun clean(raw: String): String? {
        val cleaned = raw.replace(Regex("""\s+"""), " ").trim().trim('"')
        if (cleaned.isBlank()) return null
        if (TrainedModels.tokenize(cleaned).size < ClickbaitAnalyzer.MIN_HONEST_TITLE_WORDS) return null
        val capped = if (cleaned.length > ClickbaitAnalyzer.MAX_HONEST_TITLE_CHARS) {
            cleaned.take(ClickbaitAnalyzer.MAX_HONEST_TITLE_CHARS).substringBeforeLast(" ").trim()
        } else {
            cleaned
        }
        return capped.replaceFirstChar { if (it.isLowerCase()) it.uppercase() else it.toString() }
    }
}
