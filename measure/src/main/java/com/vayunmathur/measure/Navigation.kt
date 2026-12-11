package com.vayunmathur.measure

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalView
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.OpenSettingsIfRequested
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.measure.platform.MeasureViewModel
import com.vayunmathur.measure.ui.ArMeasurePage
import com.vayunmathur.measure.ui.CompassPage
import com.vayunmathur.measure.ui.DiagnosticsPage
import com.vayunmathur.measure.ui.LevelPage
import com.vayunmathur.measure.ui.RulerPage
import com.vayunmathur.measure.ui.SavedMeasurementsPage
import com.vayunmathur.measure.ui.SettingsPage

@Composable
fun Navigation(viewModel: MeasureViewModel) {
    val backStack = rememberNavBackStack<Route>(Route.Compass)
    val settings by viewModel.settings.collectAsState()
    val view = LocalView.current
    val onToolScreen =
        when (backStack.last()) {
            Route.Compass, Route.Level, Route.Ruler, Route.ArMeasure -> true
            Route.Saved, Route.Settings, Route.Diagnostics -> false
        }
    val keepScreenOn = settings.keepScreenOn && onToolScreen
    DisposableEffect(view, keepScreenOn) {
        view.keepScreenOn = keepScreenOn
        onDispose { view.keepScreenOn = false }
    }
    backStack.OpenSettingsIfRequested(Route.Settings)
    MainNavigation(backStack) {
        entry<Route.Compass>(metadata = SiblingPage()) { CompassPage(backStack, viewModel) }
        entry<Route.Level>(metadata = SiblingPage()) { LevelPage(backStack, viewModel) }
        entry<Route.Ruler>(metadata = SiblingPage()) { RulerPage(backStack, viewModel) }
        entry<Route.ArMeasure>(metadata = SiblingPage()) { ArMeasurePage(backStack, viewModel) }
        entry<Route.Saved> { SavedMeasurementsPage(backStack, viewModel) }
        entry<Route.Settings> { SettingsPage(backStack, viewModel) }
        entry<Route.Diagnostics> { DiagnosticsPage(backStack, viewModel) }
    }
}
