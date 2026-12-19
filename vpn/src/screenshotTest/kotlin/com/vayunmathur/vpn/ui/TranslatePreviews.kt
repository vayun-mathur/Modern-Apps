package com.vayunmathur.vpn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDashboard
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconHistory
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.SwipeRouteHost
import com.vayunmathur.library.ui.TabbedPagerScaffold
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TopAppBar
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.vpn.R
import com.vayunmathur.vpn.Route
import com.vayunmathur.vpn.data.AppUsageSummary
import com.vayunmathur.vpn.data.VpnConfig
import com.vayunmathur.vpn.ui.components.BypassApp

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Non-store screenshot previews (`group = "translate"`) covering empty states,
 * loading states, exported config details, logging top-bar actions, and error
 * snackbars so `git.maproj.org/translate` has exact red-box context for every
 * translatable string in `:vpn`.
 */
class TranslatePreviews {
    private val sampleTunnel =
        VpnConfig(
            id = 1L,
            name = "Home",
            privateKey = "cA1bD2eF3gH4iJ5kL6mN7oP8qR9sT0uV1wX2yZ3aB4c=",
            publicKey = "hM8Zq2Nw1fL0kR7bT4xVc9Yg6JpS3AeD5uWnQoIrK1U=",
            address = "10.7.0.2/32",
            dns = "10.7.0.1",
            mtu = 1280,
            peerPublicKey = "Xk4Lm9Pd2QsE7vRb0TnHc5YgW8ZaJf3UoI6xNqBr1S0=",
            peerAllowedIPs = "0.0.0.0/0, ::/0",
            peerEndpoint = "vpn.example.net:51820",
            peerKeepalive = 25,
        )

    private val sampleBypassApps =
        listOf(
            BypassApp("com.vayunmathur.web", "Web", null),
            BypassApp("com.vayunmathur.maps", "Maps", null),
            BypassApp("com.vayunmathur.youpipe", "YouPipe", null),
        )

    private val sampleTopApps =
        listOf(
            AppUsageSummary("com.vayunmathur.youpipe", "YouPipe", 2_411_724_800L, 4_812L),
            AppUsageSummary("com.vayunmathur.web", "Web", 743_051_264L, 12_904L),
        )

    @PreviewTest
    @Preview(name = "90-tunnels-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90TunnelsEmpty() {
        DynamicTheme(darkTheme = true) {
            val backStack = NavBackStack<Route>(arrayOf(Route.Tunnels))
            TabbedPagerScaffold(backStack = backStack, tabs = previewTabs()) {
                ConfigListContent(
                    configs = emptyList(),
                    connectingId = null,
                    activeId = null,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "91-detail-exported", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91DetailExported() {
        DynamicTheme(darkTheme = true) {
            ConfigDetailContent(
                cfg = sampleTunnel,
                onNavigateBack = {},
                initialShowExport = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-detail-placeholder", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92DetailPlaceholder() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                VpnDetailPlaceholder(onImport = {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-bypass-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93BypassLoading() {
        DynamicTheme(darkTheme = true) {
            BypassListContent(
                apps = null,
                bypassed = emptySet(),
                onToggle = { _, _ -> },
                onNavigateBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-bypass-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94BypassEmpty() {
        DynamicTheme(darkTheme = true) {
            BypassListContent(
                apps = emptyList(),
                bypassed = emptySet(),
                onToggle = { _, _ -> },
                onNavigateBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-bypass-none-bypassed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95BypassNoneBypassed() {
        DynamicTheme(darkTheme = true) {
            BypassListContent(
                apps = sampleBypassApps,
                bypassed = emptySet(),
                onToggle = { _, _ -> },
                onNavigateBack = {},
                initialShowBypassedOnly = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-geo-no-bundles", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96GeoNoBundles() {
        DynamicTheme(darkTheme = true) {
            GeoPickerContent(
                countries = emptyList(),
                onCountryClick = {},
                onServerConnect = {},
                onServerOpen = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-geo-no-matches", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97GeoNoMatches() {
        DynamicTheme(darkTheme = true) {
            GeoCountryContent(
                country = null,
                countryCode = "DE",
                onCityClick = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-logging-top-bar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98LoggingTopBar() {
        DynamicTheme(darkTheme = true) {
            val backStack = NavBackStack<Route>(arrayOf(Route.LoggingTopApps))
            val deleteAllLogsDesc = stringResource(R.string.delete_all_logs_a11y)
            TabbedPagerScaffold(backStack = backStack, tabs = previewTabs()) {
                SwipeRouteHost(
                    backStack = backStack,
                    tabs = LOGGING_SIBLINGS.mapIndexed { index, route -> RouteTab(route, LOGGING_TABS[index]) },
                    topBar = {
                        TopAppBar(
                            title = {},
                            actions = {
                                IconButton(
                                    onClick = {},
                                    modifier = Modifier.semantics { contentDescription = deleteAllLogsDesc },
                                ) {
                                    IconDelete()
                                }
                            },
                        )
                    },
                ) {
                    TopAppsLeaderboard(topApps = sampleTopApps)
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99-action-error-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99ActionErrorSnackbars() {
        SnackbarErrorsPreview(
            messages =
                listOf(
                    R.string.need_activity_to_grant_vpn_permission,
                    R.string.cannot_open_vpn_settings,
                    R.string.cannot_open_file_picker,
                    R.string.cannot_request_vpn_permission,
                ),
        )
    }

    @PreviewTest
    @Preview(name = "100-tunnel-error-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview100TunnelErrorSnackbars() {
        SnackbarErrorsPreview(
            messages =
                listOf(
                    R.string.tunnel_error_native_unavailable,
                    R.string.tunnel_error_invalid_keys,
                    R.string.tunnel_error_invalid_endpoint,
                    R.string.tunnel_error_establish_failed,
                    R.string.tunnel_error_udp_failed,
                    R.string.tunnel_error_invalid_config,
                ),
        )
    }

    @Composable
    private fun SnackbarErrorsPreview(messages: List<Int>) {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                ConfigListContent(
                    configs = listOf(sampleTunnel),
                    connectingId = null,
                    activeId = sampleTunnel.id,
                )
                Column(
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    messages.forEach { msgRes ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                            shadowElevation = 6.dp,
                        ) {
                            Text(
                                text = stringResource(msgRes),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "101-tunnels-overflow-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview101TunnelsOverflowMenu() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                ConfigListContent(
                    configs = listOf(sampleTunnel),
                    connectingId = null,
                    activeId = sampleTunnel.id,
                )
                Surface(
                    modifier =
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 80.dp, end = 8.dp)
                            .width(200.dp),
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shadowElevation = 6.dp,
                ) {
                    Column {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.bypass_list)) },
                            onClick = {},
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.always_on_vpn)) },
                            onClick = {},
                        )
                    }
                }
            }
        }
    }

    private fun previewTabs(): List<RouteTab<Route>> =
        listOf(
            RouteTab(Route.Tunnels, "Tunnels") { IconDashboard() },
            RouteTab(Route.LoggingTopApps, "Logging") { IconHistory() },
        )
}
