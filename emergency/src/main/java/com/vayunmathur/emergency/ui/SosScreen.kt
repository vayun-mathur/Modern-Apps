package com.vayunmathur.emergency.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.integerResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.vayunmathur.emergency.R
import com.vayunmathur.emergency.intents.EmergencyIntents
import com.vayunmathur.emergency.notifications.SosActionReceiver
import com.vayunmathur.emergency.platform.SosActions
import com.vayunmathur.emergency.platform.SosCoordinator
import com.vayunmathur.emergency.platform.SosUiState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.Text
import kotlinx.coroutines.delay

private val SosContentMaxWidth = 560.dp

/**
 * The SOS countdown screen.
 *
 * Opens only when the gesture is enabled, ignores back press, counts down to placing the call,
 * and hands the countdown to [com.vayunmathur.emergency.service.SosCountdownService] when
 * dismissed without cancelling or finishing. Cancelling stops everything.
 */
class SosActivity : ComponentActivity() {
    @Suppress("UNCHECKED_CAST")
    private val coordinator: SosCoordinator by lazy {
        val remaining = remainingForIntent(intent, System.currentTimeMillis())
        ViewModelProvider(
            this,
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    SosCoordinator(application, remaining) as T
            },
        )[SosCoordinator::class.java]
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DynamicTheme {
                SosNavigation(coordinator)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // singleInstance reuses this activity (and its ViewModelStore) for a fresh SOS launch
        // (e.g. the countdown notification tap); reload the coordinator in place.
        setIntent(intent)
        if (!isFinishing) {
            coordinator.reload(remainingForIntent(intent, System.currentTimeMillis()))
        }
    }

    /** Intent extras and factories for opening the SOS countdown screen. */
    companion object {
        private const val EXTRA_REMAINING_MS = EmergencyIntents.EXTRA_REMAINING_MS
        private const val EXTRA_DEADLINE_MS = EmergencyIntents.EXTRA_DEADLINE_MS

        /** Opens the SOS screen counting down from [remainingMillis] (or the default). */
        fun intent(
            context: Context,
            remainingMillis: Long = -1,
        ): Intent =
            Intent(context, SosActivity::class.java)
                .putExtra(EXTRA_REMAINING_MS, remainingMillis)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /**
         * Opens the SOS screen counting down to a wall-clock [deadlineMillis].
         * Used for the countdown notification tap so the screen tracks the real alarm deadline.
         */
        fun intentForDeadline(
            context: Context,
            deadlineMillis: Long,
        ): Intent =
            Intent(context, SosActivity::class.java)
                .putExtra(EXTRA_DEADLINE_MS, deadlineMillis)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** Remaining time an intent asks for; deadline intents age in real time. */
        internal fun remainingForIntent(
            intent: Intent,
            nowMillis: Long,
        ): Long = EmergencyIntents.parseSosRemainingMillis(intent, nowMillis)
    }
}

/** The countdown. Preserves remaining time across recreation and caps width on wide screens. */
@Composable
fun SosScreen(
    state: SosUiState,
    actions: SosActions,
) {
    // Back press is deliberately ignored mid-countdown: leaving happens via cancel or backgrounding.
    BackHandler(enabled = true) { }

    if (!state.loaded) {
        AppScaffold(topBar = {}, refreshEnabled = false) { }
        return
    }

    if (!state.gestureEnabled) {
        AppScaffold(topBar = {}, refreshEnabled = false) { padding ->
            DesktopMaxWidthContainer(
                modifier = Modifier.padding(padding),
                maxWidth = SosContentMaxWidth,
                contentAlignment = Alignment.Center,
            ) {
                EmptyState(
                    title = stringResource(R.string.sos_not_enabled),
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        return
    }

    var remaining by rememberSaveable(state.sessionId, state.totalMillis) {
        mutableLongStateOf(state.totalMillis)
    }
    var done by rememberSaveable(state.sessionId) { mutableStateOf(false) }
    val currentRemaining by rememberUpdatedState(remaining)
    val currentDone by rememberUpdatedState(done)
    val currentActions by rememberUpdatedState(actions)
    val context = LocalContext.current
    // Screenshots render this screen with literal state; the countdown effect must not fire there.
    val inspection = LocalInspectionMode.current
    val sosTickMillis = integerResource(R.integer.sos_count_down_interval)

    // Firing the call exactly once when the clock hits zero.
    if (!inspection) {
        LaunchedEffect(state.sessionId, state.totalMillis) {
            if (done) return@LaunchedEffect
            val tick = sosTickMillis.toLong()
            var left = remaining
            while (left > 0) {
                val step = tick.coerceAtMost(left)
                delay(step)
                left -= step
                remaining = left.coerceAtLeast(0)
            }
            done = true
            context.sendBroadcast(SosActionReceiver.makeCallIntent(context))
            (context as? ComponentActivity)?.finish()
        }
    }

    // Dismissed (not cancelled, not finished, not rotating): continue countdown in the service.
    if (!inspection) {
        DisposableEffect(Unit) {
            onDispose {
                val changingConfig = (context as? ComponentActivity)?.isChangingConfigurations == true
                if (!changingConfig && !currentDone && currentRemaining > 0) {
                    currentActions.continueInBackground(currentRemaining)
                }
            }
        }
    }

    val seconds = ((remaining + 999) / 1000).toInt()
    val cancelDescription = stringResource(R.string.sos_cancel_description, state.number)
    AppScaffold(topBar = {}, refreshEnabled = false) { padding ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(padding),
            maxWidth = SosContentMaxWidth,
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = stringResource(R.string.sos_channel_name),
                    style = MaterialTheme.typography.headlineMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = stringResource(R.string.sos_subtitle, state.number, seconds),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                Spacer(Modifier.height(32.dp))
                Button(
                    onClick = {
                        done = true
                        actions.cancel()
                        (context as? ComponentActivity)?.finish()
                    },
                    modifier =
                        Modifier
                            .defaultMinSize(minWidth = 160.dp, minHeight = 56.dp)
                            .semantics { contentDescription = cancelDescription },
                ) {
                    Text(stringResource(R.string.sos_cancel))
                }
            }
        }
    }
}
