package com.vayunmathur.appstore.ui
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.platform.AppArchiving
import com.vayunmathur.appstore.platform.AppDetailActions
import com.vayunmathur.appstore.platform.AppDetailUiState
import com.vayunmathur.appstore.platform.reason

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.installer.InstallStage
import com.vayunmathur.appstore.data.security.TrustProfile
import com.vayunmathur.appstore.data.security.VerificationResult
import com.vayunmathur.library.wearlink.appstore.PhoneWearState
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconArchive
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconDownload
import com.vayunmathur.library.ui.IconGlobe
import com.vayunmathur.library.ui.IconUnarchive
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

/**
 * The primary action.
 *
 * There is exactly one full-width button and it always says what tapping it will do —
 * including mid-install, where it reports the stage instead of going dead and leaving a
 * separate progress bar to explain itself.
 */
@Composable
internal fun AppInstallActions(
    state: AppDetailUiState,
    actions: AppDetailActions,
    onUninstall: () -> Unit,
) {
    val app = state.app ?: return
    // Watch faces have no phone install action: the wear section below
    // is their only action (send to the connected watch).
    if (app.source == AppSource.WATCH_FACES) return
    val stage = state.stage
    val busy = stage != null && stage !is InstallStage.Failed

    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                busy -> Button(onClick = {}, enabled = false, modifier = Modifier.weight(1f)) {
                    Text(stageLabel(stage), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                state.isArchived -> {
                    Button(
                        onClick = { actions.restoreApp(app.packageName) },
                        modifier = Modifier.weight(1f),
                    ) {
                        IconUnarchive()
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.action_restore), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                state.hasUpdate -> {
                    Button(onClick = { actions.install(app) }, modifier = Modifier.weight(1f)) {
                        IconDownload()
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.action_update), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    FilledTonalButton(onClick = { actions.openApp(app.packageName) }) {
                        Text(stringResource(R.string.open), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                state.isInstalled -> {
                    FilledTonalButton(
                        onClick = { actions.openApp(app.packageName) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.open), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    // Archiving (API 35+) frees the APK's space but keeps
                    // the app's data; it restores from this same page.
                    if (AppArchiving.isSupported()) {
                        OutlinedButton(onClick = { actions.archiveApp(app.packageName) }) {
                            IconArchive()
                        }
                    }
                    val uninstallLabel = stringResource(R.string.uninstall)
                    OutlinedButton(
                        onClick = onUninstall,
                        modifier = Modifier.semantics { contentDescription = uninstallLabel },
                    ) { IconDelete() }
                }

                else -> Button(
                    onClick = { actions.install(app) },
                    modifier = Modifier.weight(1f),
                ) {
                    IconDownload()
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.action_install), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        if (state.isArchived) {
            Text(
                stringResource(R.string.archived_data_kept),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }

        if (state.isInstalled && state.installedInfo?.versionName != null && !state.hasUpdate) {
            Text(
                stringResource(R.string.installed_2, state.installedInfo.versionName),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }

        StageProgress(stage)
        if (stage is InstallStage.Failed) {
            TextButton(onClick = { actions.dismissInstallFailure(app.packageName) }) {
                Text(stringResource(R.string.action_dismiss))
            }
        }
    }
}

/**
 * The watch half of this listing: shown only when a watch is connected and
 * this app genuinely has a watch build, exposing where the last send got to.
 * Installs are never silent — confirmation always happens on the watch.
 */
@Composable
internal fun AppWearSection(
    state: AppDetailUiState,
    actions: AppDetailActions,
) {
    val app = state.app ?: return
    if (!state.watchConnected || !state.hasWatchVariant) return
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(R.string.wear_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() },
            )
            when {
                state.wearIneligibleReason != null -> Text(
                    state.wearIneligibleReason,
                    style = MaterialTheme.typography.bodySmall,
                )
                else -> {
                    Text(
                        when (state.wearState) {
                            PhoneWearState.SENDING -> stringResource(R.string.wear_sending)
                            PhoneWearState.ON_WATCH -> stringResource(R.string.wear_on_watch)
                            PhoneWearState.INSTALL_REQUESTED -> stringResource(R.string.wear_install_requested)
                            PhoneWearState.INSTALLED -> stringResource(R.string.wear_installed)
                            PhoneWearState.FAILED ->
                                state.wearMessage?.takeIf { it.isNotBlank() }?.let {
                                    stringResource(R.string.wear_failed, it)
                                } ?: stringResource(R.string.wear_failed_generic)
                            else -> stringResource(R.string.wear_not_sent)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    when (state.wearState) {
                        PhoneWearState.ON_WATCH -> FilledTonalButton(
                            onClick = { actions.requestWatchInstall(app.packageName) },
                        ) {
                            Text(
                                stringResource(R.string.wear_request_install),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        PhoneWearState.SENDING -> Unit
                        else -> FilledTonalButton(onClick = { actions.sendToWatch(app) }) {
                            Text(stringResource(R.string.wear_send), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/**
 * What can be checked about this app's download, and what the last install proved.
 *
 * Neutral by design: the card describes the source's own practices and this app's checks,
 * and does not claim one source is safer than another. Tapping opens the full comparison.
 */
@Composable
internal fun AppTrustCard(
    source: AppSource,
    verification: VerificationResult?,
) {
    val profile = TrustProfile.of(source)
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(profile.title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() },
            )
            when (verification) {
                is VerificationResult.Rejected -> Text(
                    stringResource(R.string.detail_install_blocked, verification.reason),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                is VerificationResult.Verified -> Text(
                    stringResource(R.string.detail_checked_on_install, verification.detail),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                is VerificationResult.Unverified -> Text(
                    stringResource(R.string.detail_installed_unverified, verification.reason),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                null -> {}
            }
        }
    }
}

@Composable
internal fun AppDetailLinks(app: UnifiedApp, actions: AppDetailActions) {
    val links = buildList<Pair<Int, String>> {
        app.website?.let { add(R.string.link_website to it) }
        app.sourceCode?.let { add(R.string.link_source to it) }
        app.privacyPolicyUrl?.let { add(R.string.link_privacy to it) }
    }
    if (links.isEmpty() && app.source != AppSource.PLAYSTORE) return
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        links.forEach { (label, url) ->
            OutlinedButton(
                onClick = { actions.openInBrowser(url) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                IconGlobe()
                Spacer(Modifier.width(8.dp))
                Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (app.source == AppSource.PLAYSTORE) {
            OutlinedButton(
                onClick = { actions.openInPlayStore(app.packageName) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.view_in_play_store), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** The remaining facts, as a plain table — deliberately last. */
@Composable
internal fun AppDetailDetails(app: UnifiedApp) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        HorizontalDivider()
        DetailRow(stringResource(R.string.detail_package), app.packageName)
        app.license?.let { DetailRow(stringResource(R.string.detail_license), it) }
        app.targetSdk?.let { DetailRow(stringResource(R.string.detail_target_sdk), it.toString()) }
        if (app.ratingCount > 0) {
            DetailRow(stringResource(R.string.detail_rating_count), formatCount(app.ratingCount))
        }
        if (app.trackers != null) {
            AppTrackersSection(
                trackers = app.trackers,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        if (app.permissions.isNotEmpty()) {
            AppPermissionsSection(
                permissions = app.permissions,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
internal fun DetailRow(label: String, value: String) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}
