package com.vayunmathur.musichoarder.intents

import android.content.Intent
import com.vayunmathur.musichoarder.domain.YtMusicUrlParser
import com.vayunmathur.musichoarder.domain.YtUrlTarget

/** Validated launch contract for `MainActivity` (`MAIN` and `ACTION_SEND` YouTube Music links). */
sealed interface HoarderLaunchIntent {
    /** Normal launcher entry with no shared payload. */
    data object Default : HoarderLaunchIntent

    /** Validated shared YouTube / YouTube Music URL targets from `ACTION_SEND`. */
    data class SharedUrls(
        val rawText: String,
        val targets: List<YtUrlTarget>,
    ) : HoarderLaunchIntent

    /** Parser validating incoming Android [Intent]s before any UI or network consumption. */
    companion object {
        private const val MAX_SHARED_TEXT_CHARS = 8_192

        fun fromIntent(intent: Intent?): HoarderLaunchIntent {
            if (intent == null) return Default
            if (intent.action != Intent.ACTION_SEND) return Default
            val mime = intent.type.orEmpty()
            if (!mime.startsWith("text/", ignoreCase = true)) return Default
            val raw =
                intent
                    .getStringExtra(Intent.EXTRA_TEXT)
                    ?.take(MAX_SHARED_TEXT_CHARS)
                    ?.trim()
                    .orEmpty()
            if (raw.isEmpty()) return Default
            val targets = YtMusicUrlParser.parseBulkInput(raw)
            return if (targets.isEmpty()) Default else SharedUrls(rawText = raw, targets = targets)
        }
    }
}
