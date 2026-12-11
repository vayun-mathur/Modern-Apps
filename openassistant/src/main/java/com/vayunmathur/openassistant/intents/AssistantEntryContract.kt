package com.vayunmathur.openassistant.intents

import android.content.Context
import android.content.Intent
import com.vayunmathur.library.log.Log
import com.vayunmathur.openassistant.MainActivity
import java.util.UUID

/**
 * Validated IPC contract for exported [MainActivity] entry intents.
 *
 * `MainActivity` is `android:exported="true"` for `MAIN`/`LAUNCHER` and `ACTION_ASSIST`, so any
 * third-party app can launch it with arbitrary extras. To prevent external prompt injection via
 * `assist_screen_text`, only handoffs created inside this process by
 * [com.vayunmathur.openassistant.service.OpenAssistantSession] carry the per-process random
 * [EXTRA_HANDOFF_TOKEN] and are accepted as screen context.
 */
object AssistantEntryContract {
    private const val TAG = "AssistantEntryContract"
    private const val MAX_SCREEN_TEXT_CHARS = 6_000

    /** Extra carrying flattened screen text from the Assist API session. */
    const val EXTRA_SCREEN_TEXT: String = "assist_screen_text"

    /** Extra carrying the cached screenshot path from the Assist API session. */
    const val EXTRA_SCREENSHOT_PATH: String = "assist_screenshot_path"

    private const val EXTRA_HANDOFF_TOKEN: String = "openassistant_assist_handoff_token"

    // Unguessable per-process secret proving the assist handoff originated in this process.
    private val processToken: String = UUID.randomUUID().toString()

    /** Builds a validated in-process assist handoff intent targeting [MainActivity]. */
    fun createAssistIntent(
        context: Context,
        screenText: String,
        screenshotPath: String?,
    ): Intent =
        Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(EXTRA_HANDOFF_TOKEN, processToken)
            putExtra(EXTRA_SCREEN_TEXT, screenText.take(MAX_SCREEN_TEXT_CHARS))
            screenshotPath?.takeIf { it.isNotBlank() }?.let { putExtra(EXTRA_SCREENSHOT_PATH, it) }
        }

    /**
     * Extracts validated assist screen text from [intent], or null if the intent is absent,
     * malformed, blank, or originated outside this process.
     */
    fun parseAssistScreenContext(intent: Intent?): String? {
        if (intent == null) return null
        return try {
            val token = intent.getStringExtra(EXTRA_HANDOFF_TOKEN)
            if (token != processToken) return null
            intent
                .getStringExtra(EXTRA_SCREEN_TEXT)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.take(MAX_SCREEN_TEXT_CHARS)
        } catch (expected: RuntimeException) {
            Log.error(TAG, "Unreadable extras on MainActivity entry intent; ignoring", expected)
            null
        }
    }
}
