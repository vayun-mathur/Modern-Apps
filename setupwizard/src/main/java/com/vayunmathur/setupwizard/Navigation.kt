package com.vayunmathur.setupwizard

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.setupwizard.platform.SetupFlow
import com.vayunmathur.setupwizard.platform.SetupViewModel
import com.vayunmathur.setupwizard.ui.FinishStep
import com.vayunmathur.setupwizard.ui.GesturesStep
import com.vayunmathur.setupwizard.ui.LocationStep
import com.vayunmathur.setupwizard.ui.MigrationStep
import com.vayunmathur.setupwizard.ui.OemUnlockStep
import com.vayunmathur.setupwizard.ui.SecurityStep
import com.vayunmathur.setupwizard.ui.WelcomeStep
import com.vayunmathur.setupwizard.ui.WifiStep
import com.vayunmathur.setupwizard.ui.dialogs.LanguagePickerDialog

@Composable
fun Navigation(viewModel: SetupViewModel) {
    // Resumed from the persisted stack, not rebuilt at Welcome: the retained back
    // stack and the ViewModel both die with the process, and a kill mid-setup (low
    // memory during a restore, a reboot into a locked bootloader) otherwise re-showed
    // every completed step. Persisted on every change below; cleared by finishSetup.
    val backStack = remember(viewModel) {
        NavBackStack(viewModel.restoredBackStack().toTypedArray())
    }
    LaunchedEffect(backStack) {
        snapshotFlow { backStack.backStack.toList() }.collect(viewModel::persistBackStack)
    }
    // The status-bar lockdown is the wizard's, not the welcome step's: a stack resumed
    // after a reboot starts at its top step and Welcome is never composed, and the
    // framework's setup-disable flags do not survive the reboot, so applying the
    // lockdown only from Welcome left the resumed wizard escapable through the shade.
    LaunchedEffect(viewModel) { viewModel.onEnterWizard() }
    val context = LocalContext.current
    val activity = LocalActivity.current
    val state = viewModel.state

    /** Moves on from a step the user can come back to. */
    fun advance(from: Route) {
        SetupFlow.next(state.isPrimaryUser, from)?.let(backStack::add)
    }

    /**
     * Moves on from a step that is finished with: the entry is replaced rather than pushed, so
     * a step that handed off to another app and came back does not sit on the stack waiting to
     * hand off a second time when the user presses back.
     */
    fun advanceReplacing(from: Route) {
        SetupFlow.next(state.isPrimaryUser, from)?.let(backStack::setLast)
    }

    /** Opens something outside the wizard that the flow does not wait on. */
    fun open(intent: Intent) {
        try {
            (activity ?: context).startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Log.status("SetupNavigation", "nothing handled ${intent.action}", e)
        }
    }

    // Setup is not a place the user can back out of: there is no other HOME activity while the
    // device is unprovisioned, so letting back finish this Activity leaves a black screen.
    BackHandler(enabled = backStack.backStack.size <= 1) {}

    MainNavigation(backStack) {
        entry<Route.Welcome> {
            WelcomeStep(
                viewModel = viewModel,
                state = state,
                onOpen = { open(it) },
                onNextOemUnlock = { backStack.add(Route.OemUnlock) },
                onNext = { advance(Route.Welcome) },
                onOpenLanguagePicker = { backStack.add(Route.LanguagePickerDialog) },
            )
        }
        entry<Route.LanguagePickerDialog>(metadata = DialogPage()) {
            LanguagePickerDialog(
                languages = viewModel::availableLanguages,
                onSelected = {
                    viewModel.setLanguage(it)
                    backStack.pop()
                },
                onDismiss = { backStack.pop() },
            )
        }
        entry<Route.OemUnlock> {
            OemUnlockStep(viewModel, state) { advanceReplacing(Route.Welcome) }
        }
        entry<Route.Wifi> {
            WifiStep(onCancelled = backStack::pop, onDone = { advanceReplacing(Route.Wifi) })
        }
        entry<Route.Location> {
            LocationStep(viewModel, state) { advance(Route.Location) }
        }
        entry<Route.Security> {
            SecurityStep(
                viewModel = viewModel,
                state = state,
                onCancelled = backStack::pop,
                onDone = { advanceReplacing(Route.Security) },
            )
        }
        entry<Route.Migration> {
            MigrationStep(
                context,
                onAdvance = { advance(it) },
                onAdvanceReplacing = { advanceReplacing(it) },
            )
        }
        entry<Route.Gestures> {
            GesturesStep(onDone = { advance(it) })
        }
        entry<Route.Finish> {
            FinishStep(viewModel, state, activity)
        }
    }
}
