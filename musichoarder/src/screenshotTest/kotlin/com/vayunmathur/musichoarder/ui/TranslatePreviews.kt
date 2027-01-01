package com.vayunmathur.musichoarder.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.musichoarder.R
import com.vayunmathur.musichoarder.domain.AudioFormat
import com.vayunmathur.musichoarder.domain.FolderLayout
import com.vayunmathur.musichoarder.domain.HoarderSettings
import com.vayunmathur.musichoarder.platform.HoarderUiState
import com.vayunmathur.musichoarder.ui.components.QueueTrackRow

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Non-store translation screenshot captures (`group = "translate"`) ensuring every translatable
 * string in `:musichoarder` receives an exact bounding box in `strings.json`.
 */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-discover-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90DiscoverEmpty() {
        HoarderPreviewTheme {
            DiscoverScreen(
                state = HoarderUiState(hasLoaded = true),
                onAction = {},
                onOpenCollection = { _, _, _ -> },
                onOpenPasteUrl = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-discover-no-results", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91DiscoverNoResults() {
        HoarderPreviewTheme {
            DiscoverScreen(
                state =
                    HoarderUiState(
                        hasLoaded = true,
                        searchQuery = "nonexistent track",
                        searchError = stringResource(R.string.error_network),
                    ),
                onAction = {},
                onOpenCollection = { _, _, _ -> },
                onOpenPasteUrl = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-collection-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92CollectionEmpty() {
        HoarderPreviewTheme {
            CollectionDetailScreen(
                collection = null,
                fallbackTitle = "Empty Album",
                isLoading = false,
                errorMessage = stringResource(R.string.error_collection_load),
                onAction = {},
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-queue-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93QueueEmpty() {
        HoarderPreviewTheme {
            QueueScreen(tracks = emptyList(), onAction = {}, onEditTags = {})
        }
    }

    @PreviewTest
    @Preview(name = "94-library-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94LibraryEmpty() {
        HoarderPreviewTheme {
            LibraryScreen(
                tracks = emptyList(),
                query = "",
                onAction = {},
                onEditTags = {},
                onClearCompleted = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-library-search-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95LibrarySearchEmpty() {
        HoarderPreviewTheme {
            LibraryScreen(
                tracks = sampleCompletedTracks,
                query = "no match",
                onAction = {},
                onEditTags = {},
                onClearCompleted = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-detail-placeholder", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96DetailPlaceholder() {
        HoarderPreviewTheme {
            Surface(modifier = Modifier.fillMaxSize()) {
                HoarderDetailPlaceholder()
            }
        }
    }

    @PreviewTest
    @Preview(name = "97-settings-opus-album", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97SettingsOpusAlbum() {
        HoarderPreviewTheme {
            SettingsScreen(
                settings =
                    HoarderSettings(
                        preferredFormat = AudioFormat.OPUS,
                        maxConcurrency = 6,
                        folderLayout = FolderLayout.ALBUM_ONLY,
                    ),
                onAction = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-settings-flat", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98SettingsFlat() {
        HoarderPreviewTheme {
            SettingsScreen(
                settings =
                    HoarderSettings(
                        preferredFormat = AudioFormat.M4A,
                        maxConcurrency = 2,
                        folderLayout = FolderLayout.FLAT,
                    ),
                onAction = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-messages-and-statuses", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99MessagesAndStatuses() {
        HoarderPreviewTheme {
            Surface(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    QueueTrackRow(
                        track = sampleCompletedTracks.first(),
                        onRetry = {},
                        onEditTags = {},
                        onRemove = {},
                    )
                    Text(stringResource(R.string.msg_no_valid_urls), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.msg_url_no_tracks), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.msg_queued_tracks, 12), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(R.string.msg_queued_with_skipped, 5, 10),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        stringResource(R.string.msg_all_duplicates_skipped),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(stringResource(R.string.msg_completed_cleared), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.msg_tags_saved), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.msg_tags_updated_file), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.msg_tags_updated_db_only), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
