package com.vayunmathur.podcasts.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.SettingsPage
import com.vayunmathur.podcasts.R
import com.vayunmathur.podcasts.data.PodcastsPrefs
import com.vayunmathur.podcasts.domain.PlaybackDomain
import com.vayunmathur.podcasts.platform.PodcastAction
import com.vayunmathur.podcasts.platform.PodcastsSettingsState

/** Settings screen built strictly with the shared [SettingsPage] DSL. */
@Composable
fun SettingsScreen(
    settings: PodcastsSettingsState,
    onAction: (PodcastAction) -> Unit,
    launchers: PodcastsSafLaunchers,
    onBack: () -> Unit,
) {
    val backSecondsFormat = stringResource(R.string.settings_seconds_format, settings.skipBackSeconds)
    val fwdSecondsFormat = stringResource(R.string.settings_seconds_format, settings.skipForwardSeconds)
    val secTemplate = stringResource(R.string.settings_seconds_format, 15)
    SettingsPage(
        title = stringResource(R.string.settings_title),
        onNavigateBack = onBack,
    ) {
        Section(title = stringResource(R.string.settings_section_playback)) {
            Choice(
                title = stringResource(R.string.settings_default_speed),
                selected = settings.defaultSpeed,
                options = PlaybackDomain.SPEED_PRESETS,
                label = PlaybackDomain::formatSpeed,
                onSelect = { onAction(PodcastAction.UpdateSettings(defaultSpeed = it)) },
            )
            Choice(
                title = stringResource(R.string.settings_skip_back),
                description = backSecondsFormat,
                selected = settings.skipBackSeconds,
                options = PodcastsPrefs.SKIP_BACK_OPTIONS,
                label = { sec -> secTemplate.replace("15", sec.toString()) },
                onSelect = { onAction(PodcastAction.UpdateSettings(skipBackSeconds = it)) },
            )
            Choice(
                title = stringResource(R.string.settings_skip_forward),
                description = fwdSecondsFormat,
                selected = settings.skipForwardSeconds,
                options = PodcastsPrefs.SKIP_FORWARD_OPTIONS,
                label = { sec -> secTemplate.replace("15", sec.toString()) },
                onSelect = { onAction(PodcastAction.UpdateSettings(skipForwardSeconds = it)) },
            )
        }
        Section(title = stringResource(R.string.settings_section_downloads)) {
            Toggle(
                title = stringResource(R.string.settings_auto_delete_played),
                description = stringResource(R.string.settings_auto_delete_played_desc),
                checked = settings.autoDeletePlayed,
                onCheckedChange = { onAction(PodcastAction.UpdateSettings(autoDeletePlayed = it)) },
            )
        }
        Section(title = stringResource(R.string.settings_section_subscriptions)) {
            Action(
                title = stringResource(R.string.import_opml),
                description = stringResource(R.string.settings_import_opml_desc),
                onClick = launchers.onImportOpml,
            )
            Action(
                title = stringResource(R.string.export_opml),
                description = stringResource(R.string.settings_export_opml_desc),
                onClick = launchers.onExportOpml,
            )
        }
    }
}
