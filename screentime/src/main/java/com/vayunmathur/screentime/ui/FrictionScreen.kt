package com.vayunmathur.screentime.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.screentime.R
import com.vayunmathur.screentime.platform.Coordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "ScreenTimeFriction"
private val FRICTION_MAX_WIDTH = 480.dp

/**
 * The launch-friction sheet: mindful nudge plus spent-timer notice.
 *
 * Shown when a usage observer fires for a watched app (nudge threshold) or when the user
 * opens a paused app's details from the suspended treatment (timer spent). Always
 * dismissible - self-managed means the user can always continue; the sheet just makes the
 * choice deliberate. `showWhenLocked` so it meets the launch, and `singleInstance` +
 * `excludeFromRecents` so it never stacks or lingers.
 */
class FrictionActivity : ComponentActivity() {
    private var frictionPackage by mutableStateOf<String?>(null)
    private var frictionNudge by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyIntent(intent)
        enableEdgeToEdge()
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        setContent {
            DynamicTheme {
                val pkg = frictionPackage
                val nudge = frictionNudge
                val appLabel by produceState<String?>(initialValue = null, pkg) {
                    value = pkg?.let { withContext(Dispatchers.IO) { labelFor(it) } }
                }
                FrictionScreen(
                    appLabel = appLabel,
                    nudge = nudge,
                    onContinue = { finish() },
                    onTakeABreak = {
                        lifecycleScope.launch {
                            // A break spends the app immediately: the normal spent path pauses
                            // it until midnight, with no timer row left behind. A DB failure
                            // here must not crash the activity or leave it on screen: the
                            // receivers broad-catch the identical call for this reason.
                            @Suppress("TooGenericExceptionCaught")
                            try {
                                if (pkg != null) {
                                    withContext(Dispatchers.IO) {
                                        Coordinator(this@FrictionActivity).onTimerReached(pkg)
                                    }
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                // Enforcement is retried by the next coordinator pass.
                                Log.error(TAG, "could not enforce break for $pkg", e)
                            } finally {
                                finish()
                            }
                        }
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIntent(intent)
    }

    private fun applyIntent(source: Intent?) {
        frictionPackage = source?.getStringExtra(EXTRA_FRICTION_PACKAGE)
        frictionNudge = source?.getBooleanExtra(EXTRA_FRICTION_NUDGE, false) ?: false
    }

    private fun labelFor(packageName: String): String? =
        runCatching {
            val info = packageManager.getApplicationInfo(packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrNull()

    /** Intent extras for launching the friction screen. */
    companion object {
        const val EXTRA_FRICTION_PACKAGE = "com.vayunmathur.screentime.extra.FRICTION_PACKAGE"
        const val EXTRA_FRICTION_NUDGE = "com.vayunmathur.screentime.extra.FRICTION_NUDGE"

        fun intent(
            context: Context,
            packageName: String?,
            nudge: Boolean,
        ): Intent =
            Intent(context, FrictionActivity::class.java)
                .putExtra(EXTRA_FRICTION_PACKAGE, packageName)
                .putExtra(EXTRA_FRICTION_NUDGE, nudge)
    }
}

@Composable
fun FrictionScreen(
    appLabel: String?,
    nudge: Boolean,
    onContinue: () -> Unit,
    onTakeABreak: () -> Unit,
) {
    var taken by rememberSaveable(appLabel, nudge) { mutableStateOf(false) }

    AppScaffold(
        title =
            stringResource(
                if (nudge) R.string.friction_nudge_title else R.string.friction_spent_title,
            ),
    ) { pad ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(pad),
            maxWidth = FRICTION_MAX_WIDTH,
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            ) {
                if (appLabel != null) {
                    Text(
                        text = appLabel,
                        style = MaterialTheme.typography.headlineSmall,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                }
                Text(
                    text =
                        stringResource(
                            if (nudge) R.string.friction_nudge_hint else R.string.friction_spent_hint,
                        ),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                if (!taken) {
                    Button(
                        onClick = {
                            taken = true
                            onTakeABreak()
                        },
                    ) {
                        Text(stringResource(R.string.friction_break))
                    }
                }
                TextButton(onClick = onContinue) {
                    Text(
                        stringResource(
                            if (nudge) R.string.friction_continue else R.string.friction_open_anyway,
                        ),
                    )
                }
            }
        }
    }
}
