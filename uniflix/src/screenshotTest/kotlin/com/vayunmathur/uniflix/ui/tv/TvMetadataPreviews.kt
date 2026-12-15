package com.vayunmathur.uniflix.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.tv.MaTvTheme
import com.vayunmathur.library.tv.TvAccent
import com.vayunmathur.library.tv.TvAppFrame
import com.vayunmathur.library.tv.TvDestination
import com.vayunmathur.library.ui.IconHome
import com.vayunmathur.library.ui.IconList
import com.vayunmathur.library.ui.IconMovie
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.IconTv
import com.vayunmathur.library.ui.IconWidgets
import com.vayunmathur.library.ui.PreviewStringCapture
import com.vayunmathur.uniflix.data.AddonEntity
import com.vayunmathur.uniflix.platform.AddonRow

/** 1920x1080-class TV: 960x540dp at 320dpi (the panel size Android TVs report). */
private const val TV = "spec:width=960dp,height=540dp,dpi=320"

private val netflixSignedInRow = AddonRow(
    entity = AddonEntity(
        dbId = 3,
        manifestUrl = "js:com.vayunmathur.uniflix.netflix",
        baseUrl = "",
        addonId = "com.vayunmathur.uniflix.netflix",
        name = "Netflix",
        version = "0.3.0",
        enabled = true,
        priority = 0,
        kind = "js",
        configJson = """{"username":"viewer@example.com","masterToken":"fixture-session","viewableId":"80000001"}""",
        updatedAt = 0L,
    ),
    isDefault = true,
)

// The exact TV guidance AddonsViewModel stores in lastError when Max
// demands an Arkose check on TV (mirrors R.string.arkose_tv_phone_sign_in).
private val maxArkoseGuidanceRow = AddonRow(
    entity = AddonEntity(
        dbId = 5,
        manifestUrl = "js:com.vayunmathur.uniflix.max",
        baseUrl = "",
        addonId = "com.vayunmathur.uniflix.max",
        name = "Max",
        version = "0.2.0",
        enabled = true,
        priority = 2,
        kind = "js",
        configJson = """{"username":"viewer@example.com"}""",
        lastError = "Security check required. Sign in on your phone first.",
        updatedAt = 0L,
    ),
    isDefault = false,
)

private val disneyErrorRow = AddonRow(
    entity = AddonEntity(
        dbId = 4,
        manifestUrl = "js:com.vayunmathur.uniflix.disneyplus",
        baseUrl = "",
        addonId = "com.vayunmathur.uniflix.disneyplus",
        name = "Disney+",
        version = "0.2.0",
        enabled = true,
        priority = 1,
        kind = "js",
        configJson = """{"username":"viewer@example.com"}""",
        lastError = "Sign-in failed: the server replied 401 with a long " +
            "explanation that the saved session has expired and the " +
            "account needs to sign in again before playback can continue.",
        updatedAt = 0L,
    ),
    isDefault = false,
)

/**
 * TV captures for `:uniflix` in the `tv` bucket: the signed-in addon card,
 * the long sign-in error card, the signed-in addon detail (sign-out,
 * Netflix viewableId, masked password), the addon detail carrying the
 * Max Arkose phone-sign-in guidance, the signing-in addon detail and the
 * playback error panel.
 * Stateless bodies only — no ViewModel, no database, no player.
 */
class TvMetadataPreviews {

    @PreviewTest
    @Preview(name = "1-tv-addons-signed-in", device = TV, group = "tv")
    @Composable
    fun Preview1TvAddonsSignedIn() {
        PreviewStringCapture {
            MaTvTheme(TvAccent.Amber) {
                Box(Modifier.fillMaxSize().background(Color(0xFF17191F))) {
                    Column(
                        Modifier.padding(48.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        TvAddonCard(row = netflixSignedInRow, onOpenDetail = {})
                        TvAddonCard(row = disneyErrorRow, onOpenDetail = {})
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "2-tv-addon-detail-signed-in", device = TV, group = "tv")
    @Composable
    fun Preview2TvAddonDetailSignedIn() {
        PreviewStringCapture {
            MaTvTheme(TvAccent.Amber) {
                TvAddonDetailContent(
                    row = netflixSignedInRow,
                    signingIn = false,
                    onToggleEnabled = {},
                    onToggleDefault = {},
                    onTest = {},
                    onRefresh = {},
                    onRemove = {},
                    onSignIn = { _, _, _ -> },
                    onSignOut = {},
                    onImportJs = {},
                    onSaveConfig = { _, _ -> },
                    initialPassword = "fixture-password",
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "3-tv-watch-playback-error", device = TV, group = "tv")
    @Composable
    fun Preview3TvWatchPlaybackError() {
        PreviewStringCapture {
            MaTvTheme(TvAccent.Amber) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    TvPlaybackErrorPanel(
                        error = "Playback failed: the provider replied 403 with a long " +
                            "explanation that this title is not available in the current " +
                            "region for the signed-in account, so no stream could be started.",
                        onRetry = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "4-tv-addon-detail-arkose-guidance", device = TV, group = "tv")
    @Composable
    fun Preview4TvAddonDetailArkoseGuidance() {
        PreviewStringCapture {
            MaTvTheme(TvAccent.Amber) {
                TvAddonDetailContent(
                    row = maxArkoseGuidanceRow,
                    signingIn = false,
                    onToggleEnabled = {},
                    onToggleDefault = {},
                    onTest = {},
                    onRefresh = {},
                    onRemove = {},
                    onSignIn = { _, _, _ -> },
                    onSignOut = {},
                    onImportJs = {},
                    onSaveConfig = { _, _ -> },
                    initialPassword = "fixture-password",
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "5-tv-addon-detail-signing-in", device = TV, group = "tv")
    @Composable
    fun Preview5TvAddonDetailSigningIn() {
        PreviewStringCapture {
            MaTvTheme(TvAccent.Amber) {
                TvAddonDetailContent(
                    row = maxArkoseGuidanceRow.copy(
                        entity = maxArkoseGuidanceRow.entity.copy(lastError = null),
                    ),
                    signingIn = true,
                    onToggleEnabled = {},
                    onToggleDefault = {},
                    onTest = {},
                    onRefresh = {},
                    onRemove = {},
                    onSignIn = { _, _, _ -> },
                    onSignOut = {},
                    onImportJs = {},
                    onSaveConfig = { _, _ -> },
                    initialPassword = "fixture-password",
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "6-tv-loading", device = TV, group = "tv")
    @Composable
    fun Preview6TvLoading() {
        PreviewStringCapture {
            MaTvTheme(TvAccent.Amber) {
                TvAppFrame(
                    destinations = listOf(
                        TvDestination("Search") { IconSearch() },
                        TvDestination("Home") { IconHome() },
                        TvDestination("Movies") { IconMovie() },
                        TvDestination("Shows") { IconTv() },
                        TvDestination("My List") { IconList() },
                        TvDestination("Stream addons") { IconWidgets() },
                    ),
                    selected = TV_TAB_HOME,
                    onSelect = {},
                    isRefreshing = true,
                ) {
                    UniflixTvLoadingScreen()
                }
            }
        }
    }
}
