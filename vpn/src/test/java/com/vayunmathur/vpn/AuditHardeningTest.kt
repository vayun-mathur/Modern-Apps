package com.vayunmathur.vpn

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.vpn.data.VpnConfig
import com.vayunmathur.vpn.data.VpnConfigEntity
import com.vayunmathur.vpn.data.VpnPrefs
import com.vayunmathur.vpn.data.WgQuickImport
import com.vayunmathur.vpn.intents.VpnIntentContract
import com.vayunmathur.vpn.service.VpnTunnelService
import com.vayunmathur.vpn.ui.BypassListContent
import com.vayunmathur.vpn.ui.ConfigDetailContent
import com.vayunmathur.vpn.ui.ConfigListContent
import com.vayunmathur.vpn.ui.VpnDetailPlaceholder
import com.vayunmathur.vpn.ui.components.BypassApp
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AuditHardeningTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    fun launchIntentContractValidatesSchemesAndRejectsAppPrivateFiles() {
        assertEquals(
            VpnIntentContract.LaunchIntent.OpenMain,
            VpnIntentContract.parseLaunchIntent(app, null),
        )
        assertEquals(
            VpnIntentContract.LaunchIntent.OpenSettings,
            VpnIntentContract.parseLaunchIntent(app, Intent(Intent.ACTION_APPLICATION_PREFERENCES)),
        )

        val externalDir = createTempDirectory("vpn-contract-ext").toFile()
        try {
            val extFile = File(externalDir, "safe.conf").apply { writeText("ok") }
            val accepted =
                VpnIntentContract.parseLaunchIntent(
                    app,
                    Intent(Intent.ACTION_VIEW, Uri.fromFile(extFile)),
                )
            assertIs<VpnIntentContract.LaunchIntent.ImportConfig>(accepted)

            val contentAccepted =
                VpnIntentContract.parseLaunchIntent(
                    app,
                    Intent(Intent.ACTION_VIEW, Uri.parse("content://com.android.externalstorage.documents/doc/1")),
                )
            assertIs<VpnIntentContract.LaunchIntent.ImportConfig>(contentAccepted)

            val privateTargets =
                listOf(
                    Uri.fromFile(File(app.filesDir, "mavpn-bundles/a/servers/s.conf")),
                    Uri.fromFile(File(app.cacheDir, "leak.conf")),
                    Uri.fromFile(File(app.dataDir, "databases/vpn-db")),
                    Uri.parse("file:///data/data/${app.packageName}/shared_prefs/secure_prefs.xml"),
                    Uri.parse("file:///data/user/0/${app.packageName}/files/a.conf"),
                    Uri.parse("file:///proc/self/environ"),
                    Uri.parse("content://${app.packageName}.fileprovider/private/vpn-db"),
                    Uri.parse("https://example.com/tunnel.conf"),
                )
            for (badUri in privateTargets) {
                val parsed = VpnIntentContract.parseLaunchIntent(app, Intent(Intent.ACTION_VIEW, badUri))
                assertIs<VpnIntentContract.LaunchIntent.RejectedImport>(parsed, "expected reject for $badUri")
            }
        } finally {
            externalDir.deleteRecursively()
        }
    }

    @Test
    fun tunnelCommandContractRejectsOversizedAndMalformedPayloadsWithoutEchoingSecrets() {
        assertEquals(
            VpnIntentContract.TunnelCommand.SystemRestore,
            VpnIntentContract.parseTunnelCommand(null),
        )
        assertEquals(
            VpnIntentContract.TunnelCommand.Disconnect,
            VpnIntentContract.parseTunnelCommand(Intent(VpnTunnelService.ACTION_DISCONNECT)),
        )

        val secret = "SUPER_SECRET_PRIVATE_KEY_BASE64="
        val badIntent =
            Intent(VpnTunnelService.ACTION_CONNECT).putExtra(
                VpnTunnelService.EXTRA_CONFIG_JSON,
                """{"privateKey":"$secret", bad""",
            )
        val invalid = VpnIntentContract.parseTunnelCommand(badIntent)
        assertIs<VpnIntentContract.TunnelCommand.InvalidConnect>(invalid)
        assertFalse(secret in invalid.reason)

        val oversized =
            Intent(VpnTunnelService.ACTION_CONNECT).putExtra(
                VpnTunnelService.EXTRA_CONFIG_JSON,
                "x".repeat(VpnIntentContract.MAX_CONFIG_JSON_CHARS + 1),
            )
        assertIs<VpnIntentContract.TunnelCommand.InvalidConnect>(VpnIntentContract.parseTunnelCommand(oversized))

        val validConfig = VpnConfig(id = 4, name = "Home", peerEndpoint = "vpn.example:51820")
        val validIntent =
            Intent(VpnTunnelService.ACTION_CONNECT).putExtra(
                VpnTunnelService.EXTRA_CONFIG_JSON,
                Json.encodeToString(validConfig),
            )
        val parsed = VpnIntentContract.parseTunnelCommand(validIntent)
        assertIs<VpnIntentContract.TunnelCommand.Connect>(parsed)
        assertEquals(4L, parsed.config.id)
    }

    @Test
    fun modelsRedactPrivateKeyAndPskInToString() {
        val priv = "PRIVATE_KEY_DO_NOT_LOG_1234567890="
        val psk = "PRESHARED_KEY_DO_NOT_LOG_12345678="
        val configStr = VpnConfig(name = "Home", privateKey = priv, peerPresharedKey = psk).toString()
        val entityStr = VpnConfigEntity(name = "Home", privateKey = priv, peerPresharedKey = psk).toString()
        val importStr =
            WgQuickImport(
                privateKey = priv,
                address = "10.0.0.2/32",
                dns = "1.1.1.1",
                mtu = 1280,
                peerPublicKey = "pub",
                peerPresharedKey = psk,
                peerAllowedIps = "0.0.0.0/0",
                peerEndpoint = "vpn.example:51820",
                peerKeepalive = 25,
            ).toString()

        for (rendered in listOf(configStr, entityStr, importStr)) {
            assertFalse(priv in rendered, "privateKey leaked in $rendered")
            assertFalse(psk in rendered, "psk leaked in $rendered")
            assertTrue("[REDACTED]" in rendered)
        }
    }

    @Test
    fun vpnPrefsSanitizePackagesDropsBlankAndCorruptEntries() {
        val cleaned =
            VpnPrefs.sanitizePackages(
                setOf("com.example.good", "  com.example.trimmed ", "", "   ", "bad\u0000pkg", "bad pkg"),
            )
        assertEquals(setOf("com.example.good", "com.example.trimmed"), cleaned)
    }

    @Test
    fun detailPlaceholderRendersPromptAndTriggersImport() {
        var imported = false
        rule.setContent {
            DynamicTheme {
                VpnDetailPlaceholder(onImport = { imported = true })
            }
        }
        rule.onNodeWithText("Select a tunnel to view its configuration").assertIsDisplayed()
        rule.onNodeWithText("Import config").performClick()
        assertTrue(imported)
    }

    @Test
    fun bypassListFiltersAndUsesUnifiedRoleSwitchRows() {
        val apps =
            listOf(
                BypassApp("com.example.alpha", "Alpha", null),
                BypassApp("com.example.beta", "Beta", null),
            )
        var toggledPkg: String? = null
        rule.setContent {
            DynamicTheme {
                BypassListContent(
                    apps = apps,
                    bypassed = setOf("com.example.beta"),
                    onToggle = { pkg, _ -> toggledPkg = pkg },
                    onNavigateBack = {},
                )
            }
        }
        val switchRoleMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)
        assertEquals(2, rule.onAllNodes(switchRoleMatcher).fetchSemanticsNodes().size)
        rule.onNodeWithText("Bypassed").performClick()
        rule.onNodeWithText("Beta").assertIsDisplayed()
        rule.onNodeWithText("Alpha").assertDoesNotExist()
        rule.onNodeWithText("Beta").performClick()
        assertEquals("com.example.beta", toggledPkg)
    }

    @Test
    fun configListExposesLiveRegionAndDisambiguatedA11yLabels() {
        val cfg = VpnConfig(id = 1, name = "Home", peerEndpoint = "vpn.example:51820")
        rule.setContent {
            DynamicTheme {
                ConfigListContent(
                    configs = listOf(cfg),
                    connectingId = null,
                    activeId = 1L,
                    selectedId = 1L,
                )
            }
        }
        val liveRegionMatcher = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        assertTrue(rule.onAllNodes(liveRegionMatcher).fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithContentDescription("Disconnect Home").assertIsDisplayed()
        rule.onNodeWithContentDescription("Delete Home").assertIsDisplayed()
    }

    @Test
    fun configDetailGroupsHeadingsAndTogglesExport() {
        val cfg =
            VpnConfig(
                id = 5,
                name = "Office",
                privateKey = "privkey1234567890abcdef",
                publicKey = "pub1",
                address = "10.0.0.2/32",
                peerPublicKey = "peerpub1",
                peerEndpoint = "office.example:51820",
            )
        rule.setContent {
            DynamicTheme {
                ConfigDetailContent(cfg = cfg, onNavigateBack = {})
            }
        }
        rule.onNodeWithText("Interface").assertIsDisplayed()
        rule.onNodeWithText("Peer").assertIsDisplayed()
        rule.onNodeWithText("Keys").assertIsDisplayed()
        rule.onNodeWithText("Export as .conf").performClick()
        rule.onNodeWithText("Hide exported .conf").assertIsDisplayed()
    }
}
