package com.vayunmathur.appstore.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.data.WearRow
import com.vayunmathur.appstore.data.WearStore
import com.vayunmathur.appstore.platform.WearInstaller
import com.vayunmathur.library.ui.IconMobileArrowRight
import com.vayunmathur.library.wearlink.WearPermissionRequirement
import com.vayunmathur.library.wearlink.WearShellActivity
import com.vayunmathur.library.wearlink.appstore.WatchAppEvent
import com.vayunmathur.library.wearlink.appstore.WatchAppPhase
import com.vayunmathur.library.wearlink.wearOpenOnPhoneItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * The whole watch store: what the phone offered, what is already downloaded
 * here, and an Install action for anything verified and waiting.
 *
 * Deliberately tiny — one scrolling column, no navigation. It reads only the
 * watch's own persisted state, so it works standalone (phone absent, app
 * cold-started) with whatever has already been downloaded.
 */
class WearMainActivity : WearShellActivity<Unit, WearStore>(Unit) {

    private var resumeTick by mutableIntStateOf(0)

    override fun requiredPermissions(): List<WearPermissionRequirement> =
        listOf(
            WearPermissionRequirement.InstallPackages,
            WearPermissionRequirement.notifications(),
        )

    // No Bluetooth prompt on this app's path: the Watch app owns the
    // conduit link and its permission. With the Watch app absent the
    // bridge stays NotInstalled/Unavailable and the local store keeps
    // working.
    override fun createStore() = WearStore.get(this).also {
        com.vayunmathur.appstore.sync.WearLinkBridge.get(this)
        it.publishWatchState()
    }

    @Composable
    override fun Screen(route: Unit, navigate: (Unit) -> Unit) {
        WearStoreScreen(store, resumeTick)
    }

    override fun onResume() {
        super.onResume()
        val store = WearStore.get(this)
        // Reconcile any INSTALLING rows whose PackageInstaller session is no longer active
        // (for instance if a prompt was dismissed or blocked by BAL while away).
        val activeSessions = runCatching {
            packageManager.packageInstaller.mySessions
                .mapNotNull { it.appPackageName }
                .toSet()
        }.getOrDefault(emptySet())
        store.reconcileInstallingSessions(activeSessions)
        resumeTick++
        // Catch installs the system prompt completed while we were away and pull
        // the latest watch-variant catalog from the phone.
        store.publishWatchState()
        com.vayunmathur.appstore.sync.WearLinkBridge.requestCatalogSync(this)
    }
}

/** Stateless list body for [WearMainActivity]; state comes from [WearStore]. */
@Composable
fun WearStoreScreen(store: WearStore, resumeTick: Int = 0) {
    val catalog by store.catalog.collectAsState()
    val phases by store.phases.collectAsState()
    val requested by store.requested.collectAsState()
    // Explicitly pass all observed snapshot inputs so Compose records reads and recomposes.
    val rows = remember(catalog, phases, requested, resumeTick) {
        store.rows(catalog, phases, requested)
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    WearStoreContent(
        rows = rows,
        onInstall = { row ->
            if (row.phase == WatchAppPhase.READY_TO_INSTALL || row.phase == WatchAppPhase.INSTALL_FAILED) {
                scope.launch(Dispatchers.IO) {
                    val started = WearInstaller.install(
                        context,
                        row.app.packageName,
                        store.apkFile(row.app.packageName),
                        store,
                    )
                    if (!started) {
                        store.applyEvent(
                            row.app.packageName,
                            WatchAppEvent.InstallFinished(installed = false),
                        )
                        store.publishWatchState()
                    }
                }
            }
        },
    )
}

/**
 * Stateless store body behind [WearStoreScreen]: rows are a parameter, so Compose
 * previews (src/screenshotTest) render literal fixtures with no store or phone.
 * This is the module's only top-level screen (deliberately one scrolling column).
 */
@Composable
internal fun WearStoreContent(
    rows: List<WearRow>,
    onInstall: (WearRow) -> Unit,
) {
    val listState = rememberScalingLazyListState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    ScalingLazyColumn(state = listState) {
        item {
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.title3,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
        }
        if (rows.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.wear_empty),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            items(rows, key = { it.app.packageName }) { row ->
                WearRowChip(row.app.name, row.phase, row.installRequested) { onInstall(row) }
            }
        }
        wearOpenOnPhoneItem(
            onClick = {
                scope.launch {
                    com.vayunmathur.appstore.sync.WearLinkBridge.get(context)
                        .sendMessage("/appstore/open-on-phone", ByteArray(0))
                }
            },
            icon = { IconMobileArrowRight(tint = LocalContentColor.current) },
        )
    }
}

/** Label resource for one watch row's phase + phone-request state. */
internal fun wearPhaseLabelRes(phase: WatchAppPhase, installRequested: Boolean): Int = when (phase) {
    WatchAppPhase.LISTED -> R.string.wear_state_listed
    WatchAppPhase.RECEIVING -> R.string.wear_state_receiving
    WatchAppPhase.REJECTED -> R.string.wear_state_rejected
    WatchAppPhase.READY_TO_INSTALL ->
        if (installRequested) R.string.wear_state_ready_requested else R.string.wear_state_ready
    WatchAppPhase.INSTALLING -> R.string.wear_state_installing
    WatchAppPhase.INSTALLED -> R.string.wear_state_installed
    WatchAppPhase.INSTALL_FAILED -> R.string.wear_state_failed
}

/** One app row: name + honest phase, tappable only when install can start. */
@Composable
private fun WearRowChip(
    name: String,
    phase: WatchAppPhase,
    installRequested: Boolean,
    onClick: () -> Unit,
) {
    val label = stringResource(wearPhaseLabelRes(phase, installRequested))
    val tappable = phase == WatchAppPhase.READY_TO_INSTALL ||
        phase == WatchAppPhase.INSTALL_FAILED
    Chip(
        onClick = onClick,
        enabled = tappable,
        label = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        secondaryLabel = { Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        colors = if (tappable) {
            ChipDefaults.primaryChipColors()
        } else {
            ChipDefaults.secondaryChipColors()
        },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
    )
}
