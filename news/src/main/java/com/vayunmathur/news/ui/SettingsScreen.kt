package com.vayunmathur.news.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.SettingsPage
import com.vayunmathur.news.R
import com.vayunmathur.news.platform.NewsViewModel

/**
 * News settings. Holds the Local news location preference. Picking a
 * location is navigation ([com.vayunmathur.news.Route.LocalLocation]),
 * not local screen state.
 */
@Composable
fun SettingsScreen(
    viewModel: NewsViewModel,
    onBack: () -> Unit,
    onOpenLocalLocation: () -> Unit,
) {
    val localLocation by viewModel.localLocation.collectAsStateWithLifecycle()
    SettingsContent(
        localLocation = localLocation,
        onBack = onBack,
        onOpenLocalLocation = onOpenLocalLocation,
    )
}

/**
 * Stateless settings body behind [SettingsScreen]: every value is a
 * parameter, so Compose previews (src/screenshotTest) render the real
 * screen from literal fixtures with no ViewModel or DataStore.
 */
@Composable
internal fun SettingsContent(
    localLocation: String?,
    onBack: () -> Unit,
    onOpenLocalLocation: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_title),
        onNavigateBack = onBack,
    ) {
        Action(
            title = stringResource(R.string.local_location_title),
            description = localLocation ?: stringResource(R.string.local_location_unset),
            onClick = onOpenLocalLocation,
        )
    }
}
