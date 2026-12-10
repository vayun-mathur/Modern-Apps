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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.integerResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.vayunmathur.emergency.R
import com.vayunmathur.emergency.notifications.SosActionReceiver
import com.vayunmathur.emergency.platform.SosActions
import com.vayunmathur.emergency.platform.SosCoordinator
import com.vayunmathur.emergency.platform.SosUiState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.Text
import kotlinx.coroutines.delay

/**
 * The SOS countdown screen.
 *
 * Mirrors GrapheneOS's `EmergencyActionActivity` + `EmergencyActionFragment`: opens only when
 * the gesture is enabled, ignores back press, counts down to placing the call, and hands the
 * countdown to [SosCountdownService][com.vayunmathur.emergency.service.SosCountdownService]
 * when dismissed without cancelling or finishing. Cancelling stops everything.
 *
 * Two substitutions: a large cancel button instead of the slide-to-confirm control (same
 * one-tap-out semantics, no custom gesture code to drift), and a text countdown instead of
 * the ring animation (motion helpers have no countdown-ring shape; the number is the signal).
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
        // (e.g. the countdown notification tap); reload the coordinator in place instead of
        // calling recreate(), which preserves the ViewModel and would count a stale clock.
        setIntent(intent)
        if (!isFinishing) {
            coordinator.reload(remainingForIntent(intent, System.currentTimeMillis()))
        }
    }

    /** Intent extras and factories for opening the SOS countdown screen. */
    companion object {
        private const val EXTRA_REMAINING_MS = "STATE_MILLIS_LEFT"
        private const val EXTRA_DEADLINE_MS = "STATE_DEADLINE_WALL_MS"

        /** Opens the SOS screen counting down from [remainingMillis] (or the default). */
        fun intent(context: Context, remainingMillis: Long = -1): Intent =
            Intent(context, SosActivity::class.java)
                .putExtra(EXTRA_REMAINING_MS, remainingMillis)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /**
         * Opens the SOS screen counting down to a wall-clock [deadlineMillis].
         * Used for the countdown notification tap: baking the remaining time at
         * notification-post time would restart the screen's clock from a stale
         * value while the real alarm keeps its original deadline, leaving a
         * cancel window that outlives the actual call.
         */
        fun intentForDeadline(context: Context, deadlineMillis: Long): Intent =
            Intent(context, SosActivity::class.java)
                .putExtra(EXTRA_DEADLINE_MS, deadlineMillis)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** Remaining time an intent asks for; deadline intents age in real time. */
        internal fun remainingForIntent(intent: Intent, nowMillis: Long): Long {
            val deadline = intent.getLongExtra(EXTRA_DEADLINE_MS, -1)
            if (deadline > 0) return (deadline - nowMillis).coerceAtLeast(0)
            return intent.getLongExtra(EXTRA_REMAINING_MS, -1)
        }
    }
}

/** The countdown. Stateless apart from the ticking clock, which the screen owns. */
@Composable
fun SosScreen(state: SosUiState, actions: SosActions) {
    // Back press is deliberately ignored mid-countdown, like the original: leaving happens
    // through cancel (stops everything) or by backgrounding (hands to the service).
    BackHandler(enabled = true) { }

    if (!state.loaded) {
        AppScaffold(topBar = {}, refreshEnabled = false) { }
        return
    }

    if (!state.gestureEnabled) {
        AppScaffold(topBar = {}, refreshEnabled = false) { padding ->
            EmptyState(
                title = stringResource(R.string.sos_not_enabled),
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        }
        return
    }

    var remaining by remember(state.sessionId, state.totalMillis) { mutableLongStateOf(state.totalMillis) }
    var done by remember(state.sessionId) { mutableStateOf(false) }
    val currentRemaining by rememberUpdatedState(remaining)
    val currentDone by rememberUpdatedState(done)
    val currentActions by rememberUpdatedState(actions)
    val context = LocalContext.current
    // Screenshots render this screen with literal state; the countdown effect must not fire
    // there (no broadcast stack, no activity to finish).
    val inspection = LocalInspectionMode.current
    val sosTickMillis = integerResource(R.integer.sos_count_down_interval)

    // Firing the call exactly once when the clock hits zero.
    if (!inspection) {
        LaunchedEffect(state.sessionId, state.totalMillis) {
            val tick = sosTickMillis.toLong()
            var left = state.totalMillis
            while (left > 0) {
                delay(tick.coerceAtMost(left))
                left -= tick.coerceAtMost(left)
                remaining = left.coerceAtLeast(0)
            }
            done = true
            context.sendBroadcast(SosActionReceiver.makeCallIntent(context))
            (context as? ComponentActivity)?.finish()
        }
    }

    // Dismissed (not cancelled, not finished): the countdown continues in the service.
    if (!inspection) {
        DisposableEffect(Unit) {
            onDispose {
                if (!currentDone && currentRemaining > 0) {
                    currentActions.continueInBackground(currentRemaining)
                }
            }
        }
    }

    val seconds = ((remaining + 999) / 1000).toInt()
    AppScaffold(topBar = {}, refreshEnabled = false) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = stringResource(R.string.sos_channel_name),
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.sos_subtitle, state.number, seconds),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(32.dp))
            Button(onClick = {
                done = true
                actions.cancel()
                (context as? ComponentActivity)?.finish()
            }) {
                Text(stringResource(R.string.sos_cancel))
            }
        }
    }
}
