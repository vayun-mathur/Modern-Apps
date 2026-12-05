package com.vayunmathur.library.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * Signals time-to-fully-drawn (TTFD) when [ready] first becomes true.
 *
 * Place this at the screen that owns the app's primary content and drive
 * [ready] from real content state — e.g. the first non-loading emission of
 * the screen's data (`hasLoaded`, a non-empty list state, or an explicit
 * loaded-empty state) — never from composition alone. The first frame stays
 * TTID (measured by [StartupTiming]); this effect is what makes
 * `reportFullyDrawn` mean "interactive with primary content", per the
 * Android performance guidance. One-shot per activity via [FullyDrawnGate]:
 * later recompositions and re-emissions do not re-signal.
 *
 * Apps whose screens cannot know when content is ready should not call
 * this at all: they report TTID only, with no fully-drawn signal, rather
 * than faking TTFD at the first frame.
 */
@Composable
fun FullyDrawnWhen(ready: Boolean) {
    val context = LocalContext.current
    val gate = remember { FullyDrawnGate() }
    LaunchedEffect(ready) {
        if (ready && gate.signal()) {
            context.findActivity()?.let { StartupTiming.onFullyDrawn(it) }
        }
    }
}
