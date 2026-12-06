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
        """(\d{1,2}):(\d{2}):(\d{2})\.(\d{3})\s+-->\s+(\d{1,2}):(\d{2}):(\d{2})\.(\d{3})"""
    )
    private val tag = Regex("""<[^>]+>""")

    fun parse(vtt: String): List<TranscriptCue> {
        val cues = mutableListOf<TranscriptCue>()
        val lines = vtt.replace("\r\n", "\n").split("\n")
        var index = 0
        var previousText: String? = null
        while (index < lines.size) {
            val match = timingLine.find(lines[index])
            if (match == null) {
                index++
                continue
            }
            val groups = match.groupValues
            val startMs = toMs(groups[1], groups[2], groups[3], groups[4])
            val endMs = toMs(groups[5], groups[6], groups[7], groups[8])
            index++
            val textLines = mutableListOf<String>()
            while (index < lines.size && lines[index].isNotBlank()) {
                textLines += lines[index]
                index++
            }
            val raw = textLines.joinToString(" ")
                .replace(tag, " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
            if (raw.isBlank() || endMs <= startMs) continue
            // Rolling captions: drop the prefix this cue shares with the last one.
            val text = if (previousText != null && raw.startsWith(previousText)) {
                raw.removePrefix(previousText).trim()
            } else {
                raw
            }
            previousText = raw
            if (text.isBlank()) continue
            cues += TranscriptCue(startMs, endMs, text)
        }
        return cues
    }

    private fun toMs(hours: String, minutes: String, seconds: String, millis: String): Long =
        ((hours.toLong() * 60 + minutes.toLong()) * 60 + seconds.toLong()) * 1000 + millis.toLong()
}
