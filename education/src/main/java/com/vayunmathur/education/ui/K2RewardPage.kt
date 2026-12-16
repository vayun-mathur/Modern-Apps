package com.vayunmathur.education.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.education.R
import com.vayunmathur.education.Route
import com.vayunmathur.education.platform.LocalNarrator
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack

/** K-2 reward: celebratory stars and praise, no numbers or percentages. */
@Composable
fun K2RewardPage(
    backStack: NavBackStack<Route>,
    stars: Int,
) {
    val narrator = LocalNarrator.current
    val celebrationSpeech = stringResource(R.string.tts_k2_reward_celebration)
    LaunchedEffect(celebrationSpeech) { narrator?.speak(celebrationSpeech) }

    val clampedStars = stars.coerceIn(1, 3)
    val starsDesc = pluralStringResource(R.plurals.stars_count, clampedStars, clampedStars)

    AppScaffold(topBar = {}) { padding ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
            ) {
                Text("🦉", fontSize = 96.sp, modifier = Modifier.clearAndSetSemantics {})
                Text(
                    "⭐".repeat(clampedStars),
                    fontSize = 56.sp,
                    modifier = Modifier.semantics { contentDescription = starsDesc },
                )
                Text(
                    stringResource(R.string.you_did_it),
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                Button(
                    onClick = {
                        narrator?.stop()
                        backStack.reset(Route.Home)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.home_1), fontSize = 24.sp)
                }
            }
        }
    }
}
