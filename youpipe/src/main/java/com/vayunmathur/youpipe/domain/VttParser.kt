package com.vayunmathur.youpipe.domain

/**
 * Parses a WebVTT caption file (the format the extractor's timed-caption
 * tracks point at) into timed [TranscriptCue]s. Pure: no Android, no I/O.
 *
 * YouTube auto-captions roll: each cue repeats the previous line and appends
 * a new one. Consecutive duplicate lines are collapsed so the transcript
 * reads as spoken text, which is what the classifier windows over.
 */
object VttParser {

    private val timingLine = Regex(
        """(?:(\d+):)?(\d{2}):(\d{2})\.(\d{3})\s+-->\s+(?:(\d+):)?(\d{2}):(\d{2})\.(\d{3})"""
    )
    private val tag = Regex("""<[^>]+>""")

    fun parse(vtt: String): List<TranscriptCue> {
        val cues = mutableListOf<TranscriptCue>()
        val lines = vtt.replace("\r\n", "\n").split("\n")
        var index = 0
        var previousLine: String? = null
        while (index < lines.size) {
            val match = timingLine.find(lines[index])
            if (match == null) {
                index++
                continue
            }
            val groups = match.groupValues
            val startMs = toMs(groups[1].ifEmpty { "0" }, groups[2], groups[3], groups[4])
            val endMs = toMs(groups[5].ifEmpty { "0" }, groups[6], groups[7], groups[8])
            index++
            val textLines = mutableListOf<String>()
            while (index < lines.size && lines[index].isNotBlank()) {
                textLines += lines[index]
                index++
            }
            // Rolling captions repeat the previous line inside the next cue;
            // keep only lines this cue actually adds.
            val cleaned = textLines
                .map { it.replace(tag, " ").replace(Regex("""\s+"""), " ").trim() }
                .filter { it.isNotBlank() }
            if (cleaned.isEmpty() || endMs <= startMs) continue
            val fresh = cleaned.filter { it != previousLine }
            previousLine = cleaned.last()
            if (fresh.isEmpty()) continue
            cues += TranscriptCue(startMs, endMs, fresh.joinToString(" "))
        }
        return cues
    }

    private fun toMs(hours: String, minutes: String, seconds: String, millis: String): Long =
        ((hours.toLong() * 60 + minutes.toLong()) * 60 + seconds.toLong()) * 1000 + millis.toLong()
}
