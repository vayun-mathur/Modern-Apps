package com.vayunmathur.musichoarder.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.SettingsPage
import com.vayunmathur.musichoarder.R
import com.vayunmathur.musichoarder.data.MusicHoarderPrefs
import com.vayunmathur.musichoarder.domain.AudioFormat
import com.vayunmathur.musichoarder.domain.FolderLayout
import com.vayunmathur.musichoarder.domain.HoarderSettings
import com.vayunmathur.musichoarder.platform.HoarderAction

/** Settings screen built strictly with the shared [SettingsPage] DSL. */
@Composable
fun SettingsScreen(
    settings: HoarderSettings,
    onAction: (HoarderAction) -> Unit,
) {
    val m4aLabel = stringResource(R.string.settings_format_m4a)
    val opusLabel = stringResource(R.string.settings_format_opus)
    val layoutArtistAlbum = stringResource(R.string.settings_layout_artist_album)
    val layoutAlbumOnly = stringResource(R.string.settings_layout_album_only)
    val layoutFlat = stringResource(R.string.settings_layout_flat)
    val concurrencyTemplate = stringResource(R.string.settings_concurrency_value, 4)

    SettingsPage(
        title = stringResource(R.string.tab_settings),
    ) {
        Section(title = stringResource(R.string.settings_section_audio)) {
            Choice(
                title = stringResource(R.string.settings_format),
                selected = settings.preferredFormat,
                options = AudioFormat.entries,
                label = { fmt ->
                    when (fmt) {
                        AudioFormat.M4A -> m4aLabel
                        AudioFormat.OPUS -> opusLabel
                    }
                },
                onSelect = { onAction(HoarderAction.UpdateSettings(preferredFormat = it)) },
            )
            Choice(
                title = stringResource(R.string.settings_concurrency),
                description = stringResource(R.string.settings_concurrency_value, settings.maxConcurrency),
                selected = settings.maxConcurrency,
                options = MusicHoarderPrefs.CONCURRENCY_OPTIONS,
                label = { count -> concurrencyTemplate.replace("4", count.toString()) },
                onSelect = { onAction(HoarderAction.UpdateSettings(maxConcurrency = it)) },
            )
        }
        Section(title = stringResource(R.string.settings_section_library)) {
            Choice(
                title = stringResource(R.string.settings_folder_layout),
                selected = settings.folderLayout,
                options = FolderLayout.entries,
                label = { layout ->
                    when (layout) {
                        FolderLayout.ARTIST_ALBUM -> layoutArtistAlbum
                        FolderLayout.ALBUM_ONLY -> layoutAlbumOnly
                        FolderLayout.FLAT -> layoutFlat
                    }
                },
                onSelect = { onAction(HoarderAction.UpdateSettings(folderLayout = it)) },
            )
            Toggle(
                title = stringResource(R.string.settings_embed_cover),
                description = stringResource(R.string.settings_embed_cover_desc),
                checked = settings.embedCoverArt,
                onCheckedChange = { onAction(HoarderAction.UpdateSettings(embedCoverArt = it)) },
            )
            Toggle(
                title = stringResource(R.string.settings_embed_lyrics),
                description = stringResource(R.string.settings_embed_lyrics_desc),
                checked = settings.embedLyrics,
                onCheckedChange = { onAction(HoarderAction.UpdateSettings(embedLyrics = it)) },
            )
            Toggle(
                title = stringResource(R.string.settings_skip_duplicates),
                description = stringResource(R.string.settings_skip_duplicates_desc),
                checked = settings.skipDuplicates,
                onCheckedChange = { onAction(HoarderAction.UpdateSettings(skipDuplicates = it)) },
            )
        }
    }
}
