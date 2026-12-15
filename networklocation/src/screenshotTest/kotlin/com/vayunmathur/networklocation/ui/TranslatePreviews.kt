package com.vayunmathur.networklocation.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.downloadservice.FileProgressItem
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.networklocation.R

/** Phone-shaped, roughly 1080x2340 at xxhdpi — matches [MetadataPreviews]. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private val MIN_TOUCH_TARGET = 48.dp

private const val WIFI_DOWNLOAD_PROGRESS = 0.42
private const val WIFI_DOWNLOAD_SPEED_MBPS = 18.4
private const val WIFI_FAILED_PROGRESS = 0.18
private const val GPS_ACCURACY_M = 5f
private const val GPS_STALE_ACCURACY_M = 12f
private const val NETWORK_ACCURACY_M = 18f
private const val FIX_AGE_SECONDS = 12
private const val FIX_AGE_MINUTES = 4
private const val FIX_AGE_HOURS = 2
private const val NETWORK_DISTANCE_M = 142f
private const val GEOCODER_DISTANCE_M = 14f
private const val GEOCODER_UNNAMED_DISTANCE_M = 8f
private const val GPS_COORDS = "37.421500, -122.084000"
private const val NETWORK_COORDS = "37.422500, -122.085000"
private const val GEOCODER_COORDS = "37.421600, -122.084100"

/**
 * Non-store screenshot captures (`group = "translate"`) covering every remaining UI state,
 * error, and snackbar in `:networklocation` so `git.maproj.org/translate` has exact red-box
 * visual context for every translatable string.
 */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-setup-downloading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90SetupDownloading() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.app_name)) { padding ->
                DesktopMaxWidthContainer(Modifier.padding(padding)) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(Spacing.lg),
                    ) {
                        SectionHeading(stringResource(R.string.offline_databases_title))
                        Text(
                            text = stringResource(R.string.offline_databases_summary),
                            modifier = Modifier.padding(top = Spacing.xs),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Column(
                            modifier = Modifier.padding(top = Spacing.lg),
                            verticalArrangement = Arrangement.spacedBy(Spacing.lg),
                        ) {
                            DatabaseRow(
                                label = stringResource(R.string.db_geocoder_label),
                                progress = 1.0,
                                speedMbps = 0.0,
                                isDone = true,
                            )
                            DatabaseRow(
                                label = stringResource(R.string.db_wifi_label),
                                progress = WIFI_DOWNLOAD_PROGRESS,
                                speedMbps = WIFI_DOWNLOAD_SPEED_MBPS,
                                isDone = false,
                            )
                            DatabaseRow(
                                label = stringResource(R.string.db_cell_label),
                                progress = 0.0,
                                speedMbps = 0.0,
                                isDone = false,
                            )
                        }
                        Button(
                            onClick = {},
                            enabled = false,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(top = Spacing.lg)
                                    .heightIn(min = MIN_TOUCH_TARGET),
                        ) {
                            Text(
                                text = stringResource(R.string.downloading_over_wifi),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "91-setup-download-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91SetupDownloadFailed() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.app_name),
                snackbarHost = {
                    Snackbar(modifier = Modifier.padding(Spacing.lg)) {
                        Text(stringResource(R.string.download_start_failed))
                    }
                },
            ) { padding ->
                DesktopMaxWidthContainer(Modifier.padding(padding)) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(Spacing.lg),
                    ) {
                        SectionHeading(stringResource(R.string.offline_databases_title))
                        Text(
                            text = stringResource(R.string.offline_databases_summary),
                            modifier = Modifier.padding(top = Spacing.xs),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Column(
                            modifier = Modifier.padding(top = Spacing.lg),
                            verticalArrangement = Arrangement.spacedBy(Spacing.lg),
                        ) {
                            DatabaseRow(
                                label = stringResource(R.string.db_geocoder_label),
                                progress = 1.0,
                                speedMbps = 0.0,
                                isDone = true,
                            )
                            DatabaseRow(
                                label = stringResource(R.string.db_wifi_label),
                                progress = WIFI_FAILED_PROGRESS,
                                speedMbps = 0.0,
                                isDone = false,
                            )
                            DatabaseRow(
                                label = stringResource(R.string.db_cell_label),
                                progress = 0.0,
                                speedMbps = 0.0,
                                isDone = false,
                            )
                        }
                        Text(
                            text = stringResource(R.string.download_failed),
                            modifier = Modifier.padding(top = Spacing.md),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Button(
                            onClick = {},
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(top = Spacing.lg)
                                    .heightIn(min = MIN_TOUCH_TARGET),
                        ) {
                            Text(
                                text = stringResource(R.string.retry_download),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "92-status-no-permission", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92StatusNoPermission() {
        DynamicTheme(darkTheme = true) {
            StatusPreviewFrame {
                SectionHeading(stringResource(R.string.live_check_title))
                Text(
                    text = stringResource(R.string.location_permission_needed),
                    modifier = Modifier.padding(top = Spacing.xs),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                InstalledDatabasesBlock(Modifier.padding(top = Spacing.xl))
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-status-live-found", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93StatusLiveFound() {
        DynamicTheme(darkTheme = true) {
            StatusPreviewFrame {
                SectionHeading(stringResource(R.string.live_check_title))
                FixPreviewCard(
                    title = stringResource(R.string.provider_gps),
                    coordsText = GPS_COORDS,
                    details =
                        listOf(
                            stringResource(R.string.fix_accuracy, GPS_ACCURACY_M),
                            stringResource(R.string.fix_age_seconds, FIX_AGE_SECONDS),
                        ),
                )
                FixPreviewCard(
                    title = stringResource(R.string.provider_network),
                    coordsText = NETWORK_COORDS,
                    details =
                        listOf(
                            stringResource(R.string.fix_accuracy, NETWORK_ACCURACY_M),
                            stringResource(R.string.fix_age_minutes, FIX_AGE_MINUTES),
                            stringResource(R.string.distance_from_gps, NETWORK_DISTANCE_M),
                        ),
                )
                GeocodePreviewCard {
                    Text(
                        text = "123 Main St",
                        modifier = Modifier.padding(top = Spacing.xs),
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Main St, Springfield, CA, 12345, US",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text =
                            stringResource(
                                R.string.geocoder_record_detail,
                                GEOCODER_COORDS,
                                GEOCODER_DISTANCE_M,
                            ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                InstalledDatabasesBlock(Modifier.padding(top = Spacing.xl))
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-status-stale-unnamed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94StatusStaleUnnamed() {
        DynamicTheme(darkTheme = true) {
            StatusPreviewFrame {
                SectionHeading(stringResource(R.string.live_check_title))
                FixPreviewCard(
                    title = stringResource(R.string.provider_gps),
                    coordsText = GPS_COORDS,
                    details =
                        listOf(
                            stringResource(R.string.fix_accuracy, GPS_STALE_ACCURACY_M),
                            stringResource(R.string.fix_age_hours, FIX_AGE_HOURS),
                        ),
                )
                GeocodePreviewCard {
                    Text(
                        text = stringResource(R.string.unnamed_place),
                        modifier = Modifier.padding(top = Spacing.xs),
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Springfield, CA, US",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text =
                            stringResource(
                                R.string.geocoder_record_detail,
                                GPS_COORDS,
                                GEOCODER_UNNAMED_DISTANCE_M,
                            ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                InstalledDatabasesBlock(Modifier.padding(top = Spacing.xl))
            }
        }
    }

    @PreviewTest
    @Preview(name = "95-status-geocoder-states", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95StatusGeocoderStates() {
        DynamicTheme(darkTheme = true) {
            StatusPreviewFrame {
                SectionHeading(stringResource(R.string.live_check_title))
                GeocodePreviewCard {
                    Text(
                        text = stringResource(R.string.geocoder_looking),
                        modifier = Modifier.padding(top = Spacing.xs),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                GeocodePreviewCard {
                    Text(
                        text = stringResource(R.string.geocoder_no_match),
                        modifier = Modifier.padding(top = Spacing.xs),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                GeocodePreviewCard {
                    Text(
                        text = stringResource(R.string.geocoder_failed, "Offline geocoder unavailable"),
                        modifier = Modifier.padding(top = Spacing.xs),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                InstalledDatabasesBlock(Modifier.padding(top = Spacing.xl))
            }
        }
    }

    @Composable
    private fun StatusPreviewFrame(content: @Composable () -> Unit) {
        AppScaffold(title = stringResource(R.string.app_name)) { padding ->
            DesktopMaxWidthContainer(Modifier.padding(padding)) {
                Column(modifier = Modifier.fillMaxWidth().padding(Spacing.lg)) {
                    content()
                }
            }
        }
    }

    @Composable
    private fun SectionHeading(text: String) {
        Text(
            text = text,
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }

    @Composable
    private fun DatabaseRow(
        label: String,
        progress: Double,
        speedMbps: Double,
        isDone: Boolean,
    ) {
        Box(Modifier.semantics(mergeDescendants = true) {}) {
            FileProgressItem(
                label = label,
                progress = progress,
                speedMbps = speedMbps,
                isDone = isDone,
            )
        }
    }

    @Composable
    private fun InstalledDatabasesBlock(modifier: Modifier = Modifier) {
        Column(modifier) {
            SectionHeading(stringResource(R.string.offline_databases_title))
            Text(
                text = stringResource(R.string.offline_databases_installed),
                modifier = Modifier.padding(top = Spacing.xs),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    @Composable
    private fun FixPreviewCard(
        title: String,
        coordsText: String,
        details: List<String>,
    ) {
        Card(
            Modifier
                .fillMaxWidth()
                .padding(top = Spacing.md)
                .semantics(mergeDescendants = true) {},
        ) {
            Column(Modifier.padding(Spacing.lg)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = coordsText,
                    modifier = Modifier.padding(top = Spacing.xs),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    details.forEachIndexed { index, part ->
                        if (index > 0) {
                            Text(
                                text = "·",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = part,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun GeocodePreviewCard(body: @Composable () -> Unit) {
        Card(
            Modifier
                .fillMaxWidth()
                .padding(top = Spacing.md)
                .semantics(mergeDescendants = true) {},
        ) {
            Column(Modifier.padding(Spacing.lg)) {
                Text(
                    text = stringResource(R.string.provider_geocoder),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                body()
            }
        }
    }
}
