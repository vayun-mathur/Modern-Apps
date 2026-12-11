package com.vayunmathur.setupwizard

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.ui.ExternalIntents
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
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
fun Navigation(viewModel: SetupViewModel) {
    // Resumed from the persisted stack so process death or a reboot mid-setup continues
    // at the current step; persisted on every change below and cleared by finishSetup.
    val backStack = remember(viewModel) { NavBackStack(viewModel.restoredBackStack().toTypedArray()) }
    LaunchedEffect(backStack) {
        snapshotFlow { backStack.backStack.toList() }.distinctUntilChanged().collect(viewModel::persistBackStack)
    }
    // Status-bar lockdown belongs to the wizard, not Welcome: a resumed stack skips Welcome.
    LaunchedEffect(viewModel) { viewModel.onEnterWizard() }
    val context = LocalContext.current
    val activity = LocalActivity.current
    val advance: (Route) -> Unit = { SetupFlow.next(viewModel.state.isPrimaryUser, it)?.let(backStack::add) }
    val advanceReplacing: (Route) -> Unit = {
        SetupFlow.next(viewModel.state.isPrimaryUser, it)?.let(backStack::setLast)
    }
    // No other HOME activity exists while unprovisioned; blocking root back avoids a blank screen.
    BackHandler(enabled = backStack.backStack.size <= 1) {}

    MainNavigation(backStack) {
        entry<Route.Welcome> {
            WelcomeStep(
                viewModel = viewModel,
                state = viewModel.state,
                onOpen = { ExternalIntents.launch(activity ?: context, it) },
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
                onDismiss = backStack::pop,
                selectedLocale = viewModel.system.currentLocale(),
            )
        }
        entry<Route.OemUnlock> { OemUnlockStep(viewModel, viewModel.state) { advanceReplacing(Route.Welcome) } }
        entry<Route.Wifi> { WifiStep(backStack::pop) { advanceReplacing(Route.Wifi) } }
        entry<Route.Location> { LocationStep(viewModel, viewModel.state) { advance(Route.Location) } }
        entry<Route.Security> {
            SecurityStep(viewModel, viewModel.state, backStack::pop) { advanceReplacing(Route.Security) }
        }
        entry<Route.Migration> { MigrationStep(context, advance, advanceReplacing) }
        entry<Route.Gestures> { GesturesStep(advance) }
        entry<Route.Finish> { FinishStep(viewModel, viewModel.state, activity) }
    }
}
