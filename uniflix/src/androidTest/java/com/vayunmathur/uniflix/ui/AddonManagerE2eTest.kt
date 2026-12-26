package com.vayunmathur.uniflix.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.uniflix.data.AddonPrefs
import com.vayunmathur.uniflix.data.UniflixRepository
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.ADDONS_DESC
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.ALPHA_ADDON_ID
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.ALPHA_MANIFEST_URL
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.ALPHA_NAME
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.ALPHA_UPDATED_VERSION
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.ALPHA_VERSION
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.BETA_ADDON_ID
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.BETA_LAST_ERROR
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.BETA_NAME
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.BETA_SECRET_COOKIE
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.BETA_SECRET_PASSWORD
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.BETA_SECRET_USER
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.BETA_VERSION
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.NETFLIX_NAME
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.clearTransport
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.clickCenter
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.clickDesc
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.clickNearestToAnchor
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.clickText
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.fillFieldForLabel
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.fillFirstField
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.installCatalogAndAddonTransport
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.launchApp
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.packageName
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.readClipboardText
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.resetState
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.scrollToButtonByText
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.scrollToText
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.scrollUpToText
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.seedJsAddon
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.seedNetflixJsAddon
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.seedUrlAddon
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.targetContext
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.waitButtonByText
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.waitDesc
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.waitGone
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.waitText
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.waitUntil
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end coverage of the Addon Manager (`AddonsScreen` / `AddonsContent`),
 * `AddAddonDialog`, and `AddonDetailScreen` for both URL and JS addons:
 * - Empty manager state + top-bar actions
 * - `AddAddonDialog`: blank-URL disabled Add button, Cancel, invalid URL,
 *   insecure HTTP rejection, unreachable HTTPS rejection, and valid Confirm
 * - List card actions: priority move up/down, default star set/clear,
 *   enable/disable switch (incl. clearing default), manifest refresh, delete
 * - URL addon detail: enable/disable, default toggle, Test, Refresh manifest,
 *   Copy diagnostics (verified via clipboard), Settings JSON save, Remove addon
 * - JS addon detail: signed-in badge, error card, Copy diagnostics secret
 *   redaction, offline QuickJS probe Test, Sign out, Sign in, enable/default
 *   toggles, Netflix `viewableId` field, and Remove addon
 */
@RunWith(AndroidJUnit4::class)
class AddonManagerE2eTest {
    @Before
    fun setUp() {
        resetState()
    }

    @After
    fun tearDown() {
        clearTransport()
    }

    @Test
    fun addons_emptyStateAndAddAddonDialogValidationCancelAndConfirm() {
        installCatalogAndAddonTransport()
        val device = launchApp()

        // 1. Open empty Addon Manager from Home top-bar action.
        clickDesc(device, ADDONS_DESC)
        waitText(device, ADDONS_TITLE)
        waitText(device, NO_ADDONS_YET)
        waitText(device, ADD_ADDON)
        waitText(device, IMPORT_JS)
        waitDesc(device, REFRESH_ALL_DESC)
        waitDesc(device, IMPORT_JS_DESC)

        // 2. Open AddAddonDialog: blank URL disables Add; Cancel dismisses cleanly.
        clickText(device, ADD_ADDON)
        waitText(device, ADD_STREAM_ADDON)
        waitText(device, ADDON_URL_EXAMPLE)
        waitText(device, IMPORT_JS_INSTEAD)
        val disabledAdd = waitButtonByText(device, ADD_BUTTON)
        assertFalse("Add must be disabled while addon URL is blank", disabledAdd.isEnabled)
        clickText(device, CANCEL_BUTTON)
        waitGone(device, By.text(ADD_STREAM_ADDON), ADD_STREAM_ADDON)
        waitText(device, NO_ADDONS_YET)

        // 3. Invalid non-URL string is rejected; list stays empty.
        clickText(device, ADD_ADDON)
        waitText(device, ADD_STREAM_ADDON)
        fillFirstField(device, INVALID_URL)
        clickText(device, ADD_BUTTON)
        waitGone(device, By.text(ADD_STREAM_ADDON), ADD_STREAM_ADDON)
        waitText(device, NO_ADDONS_YET)
        assertNull(device.findObject(By.textContains("not-a-url")))

        // 4. Insecure remote HTTP URL is rejected as InsecureUrl; list stays empty.
        clickText(device, ADD_ADDON)
        waitText(device, ADD_STREAM_ADDON)
        fillFirstField(device, INSECURE_URL)
        clickText(device, ADD_BUTTON)
        waitGone(device, By.text(ADD_STREAM_ADDON), ADD_STREAM_ADDON)
        waitText(device, NO_ADDONS_YET)
        assertNull(device.findObject(By.textContains("example.com")))

        // 5. Valid-format unreachable HTTPS URL (404 from transport) installs nothing.
        clickText(device, ADD_ADDON)
        waitText(device, ADD_STREAM_ADDON)
        fillFirstField(device, UNREACHABLE_URL)
        clickText(device, ADD_BUTTON)
        waitGone(device, By.text(ADD_STREAM_ADDON), ADD_STREAM_ADDON)
        waitText(device, NO_ADDONS_YET)
        assertNull(device.findObject(By.textContains("missing.example.test")))

        // 6. Valid HTTPS manifest URL served by deterministic transport installs cleanly.
        clickText(device, ADD_ADDON)
        waitText(device, ADD_STREAM_ADDON)
        fillFirstField(device, ALPHA_MANIFEST_URL)
        val confirmAdd = waitButtonByText(device, ADD_BUTTON)
        assertTrue("Add must be enabled for a non-blank URL", confirmAdd.isEnabled)
        clickCenter(device, confirmAdd)
        waitGone(device, By.text(ADD_STREAM_ADDON), ADD_STREAM_ADDON)
        waitText(device, ALPHA_NAME)
        waitText(device, "v$ALPHA_VERSION")
        assertNull(device.findObject(By.text(NO_ADDONS_YET)))
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun addons_listActions_priorityDefaultStarEnableRefreshAndDelete() {
        val alphaDbId = seedUrlAddon(priority = 0, lastError = null)
        seedJsAddon(priority = 1, signedIn = true, lastError = BETA_LAST_ERROR)
        installCatalogAndAddonTransport(alphaVersion = ALPHA_UPDATED_VERSION)
        val repo = UniflixRepository.get(targetContext())
        val prefs = AddonPrefs(targetContext())

        val device = launchApp()
        clickDesc(device, ADDONS_DESC)
        waitText(device, ALPHA_NAME)
        waitText(device, "v$ALPHA_VERSION")
        waitText(device, BETA_NAME)
        waitText(device, "v$BETA_VERSION")
        waitText(device, SIGNED_IN)
        waitText(device, BETA_LAST_ERROR)

        // 1. Priority ordering: Alpha starts above Beta; move Beta up, then down.
        assertTrue(
            "Alpha should start above Beta",
            waitText(device, ALPHA_NAME).visibleBounds.top < waitText(device, BETA_NAME).visibleBounds.top,
        )
        clickDesc(device, "Move $BETA_NAME up")
        waitUntil(message = "Beta never moved above Alpha") {
            val alphaTop = device.findObject(By.text(ALPHA_NAME))?.visibleBounds?.top ?: return@waitUntil false
            val betaTop = device.findObject(By.text(BETA_NAME))?.visibleBounds?.top ?: return@waitUntil false
            betaTop < alphaTop
        }
        clickDesc(device, "Move $BETA_NAME down")
        waitUntil(message = "Alpha never returned above Beta") {
            val alphaTop = device.findObject(By.text(ALPHA_NAME))?.visibleBounds?.top ?: return@waitUntil false
            val betaTop = device.findObject(By.text(BETA_NAME))?.visibleBounds?.top ?: return@waitUntil false
            alphaTop < betaTop
        }

        // 2. Default star set & clear on Alpha card.
        val alphaSwitch = waitDesc(device, "Enable $ALPHA_NAME")
        clickNearestToAnchor(device, By.desc(SET_DEFAULT_DESC), alphaSwitch, "Alpha default star")
        waitDesc(device, CLEAR_DEFAULT_DESC)
        waitUntil(message = "defaultAddonDbId never persisted") {
            runBlocking { prefs.defaultAddonDbId.first() == alphaDbId }
        }
        clickDesc(device, CLEAR_DEFAULT_DESC)
        waitGone(device, By.desc(CLEAR_DEFAULT_DESC), CLEAR_DEFAULT_DESC)
        waitUntil(message = "defaultAddonDbId never cleared") {
            runBlocking { prefs.defaultAddonDbId.first() == null }
        }

        // 3. Disabling the default addon clears the default star too.
        clickNearestToAnchor(device, By.desc(SET_DEFAULT_DESC), waitDesc(device, "Enable $ALPHA_NAME"), "Alpha star")
        waitDesc(device, CLEAR_DEFAULT_DESC)
        clickDesc(device, "Enable $ALPHA_NAME")
        waitGone(device, By.desc(CLEAR_DEFAULT_DESC), CLEAR_DEFAULT_DESC)
        waitUntil(message = "Alpha never disabled and cleared default") {
            runBlocking {
                repo.addonById(alphaDbId)?.enabled == false && prefs.defaultAddonDbId.first() == null
            }
        }
        clickDesc(device, "Enable $ALPHA_NAME")
        waitUntil(message = "Alpha never re-enabled") {
            runBlocking { repo.addonById(alphaDbId)?.enabled == true }
        }

        // 4. Refresh manifest on Alpha updates its version from v1.2.0 to v1.3.0.
        clickDesc(device, "Refresh $ALPHA_NAME")
        waitText(device, "v$ALPHA_UPDATED_VERSION")
        // Refreshing a JS plugin stays intact (no crash).
        clickDesc(device, "Refresh $BETA_NAME")
        waitText(device, BETA_NAME)

        // 5. Delete Alpha from the list card; Beta remains.
        clickDesc(device, "Remove $ALPHA_NAME")
        waitGone(device, By.text(ALPHA_NAME), ALPHA_NAME)
        waitText(device, BETA_NAME)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun addonDetail_urlAddon_enableDefaultTestRefreshConfigCopyDiagnosticsAndRemove() {
        val alphaDbId = seedUrlAddon(priority = 0, lastError = URL_INITIAL_ERROR)
        installCatalogAndAddonTransport()
        val repo = UniflixRepository.get(targetContext())
        val prefs = AddonPrefs(targetContext())

        val device = launchApp()
        clickDesc(device, ADDONS_DESC)
        waitText(device, ALPHA_NAME)
        clickNearestToAnchor(device, By.text(DETAILS_BUTTON), waitDesc(device, "Remove $ALPHA_NAME"), "Alpha Details")

        // 1. Verify URL addon detail metadata & initial error card.
        waitText(device, ALPHA_NAME)
        waitText(device, "Manifest: $ALPHA_MANIFEST_URL")
        waitText(device, "Version: $ALPHA_VERSION")
        waitText(device, URL_INITIAL_ERROR)

        // 2. Enable/disable toggle on detail screen.
        clickText(device, ENABLED_LABEL)
        waitUntil(message = "URL addon not disabled") {
            runBlocking { repo.addonById(alphaDbId)?.enabled == false }
        }
        clickText(device, ENABLED_LABEL)
        waitUntil(message = "URL addon not re-enabled") {
            runBlocking { repo.addonById(alphaDbId)?.enabled == true }
        }

        // 3. Default addon toggle on detail screen.
        clickText(device, DEFAULT_ADDON_LABEL)
        waitUntil(message = "URL addon default not set") {
            runBlocking { prefs.defaultAddonDbId.first() == alphaDbId }
        }
        clickText(device, DEFAULT_ADDON_LABEL)
        waitUntil(message = "URL addon default not cleared") {
            runBlocking { prefs.defaultAddonDbId.first() == null }
        }

        // 4. Copy diagnostics writes safe diagnostic block to clipboard.
        clickText(device, COPY_DIAGNOSTICS)
        waitUntil(message = "URL addon diagnostics never reached clipboard") {
            val clip = readClipboardText().orEmpty()
            clip.contains("UniFlix diagnostics") && clip.contains("Plugin ID: $ALPHA_ADDON_ID")
        }
        val urlDiag = readClipboardText().orEmpty()
        assertTrue(urlDiag.contains("Plugin version: $ALPHA_VERSION"))
        assertTrue(urlDiag.contains("Plugin type: http"))
        assertTrue(urlDiag.contains("Signed in: false"))
        assertTrue(urlDiag.contains("Last error: $URL_INITIAL_ERROR"))

        // 5. Test reaches manifest via transport and clears lastError.
        clickText(device, TEST_BUTTON)
        waitGone(device, By.text(URL_INITIAL_ERROR), URL_INITIAL_ERROR)
        waitUntil(message = "URL addon lastError not cleared by Test") {
            runBlocking { repo.addonById(alphaDbId)?.lastError == null }
        }

        // 6. Refresh manifest succeeds cleanly.
        clickText(device, REFRESH_MANIFEST)
        waitText(device, "Version: $ALPHA_VERSION")

        // 7. Edit & save Settings JSON.
        scrollToText(device, ADDON_SETTINGS_HEADING)
        val initialSave = scrollToButtonByText(device, SAVE_SETTINGS)
        assertFalse("Save settings must be disabled while unchanged", initialSave.isEnabled)
        fillFieldForLabel(device, SETTINGS_JSON_LABEL, UPDATED_CONFIG_JSON)
        val enabledSave = scrollToButtonByText(device, SAVE_SETTINGS)
        assertTrue("Save settings must be enabled after edit", enabledSave.isEnabled)
        clickCenter(device, enabledSave)
        waitUntil(message = "URL addon configJson never persisted") {
            runBlocking { repo.addonById(alphaDbId)?.configJson == UPDATED_CONFIG_JSON }
        }

        // 8. Remove addon pops back to AddonsScreen empty state.
        clickCenter(device, scrollToText(device, REMOVE_ADDON))
        waitText(device, ADDONS_TITLE)
        waitText(device, NO_ADDONS_YET)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun addonDetail_jsAddon_copyDiagnosticsRedactionTestSignOutSignInNetflixAndRemove() {
        val betaDbId = seedJsAddon(priority = 0, signedIn = true, lastError = BETA_LAST_ERROR)
        seedNetflixJsAddon(priority = 1)
        val repo = UniflixRepository.get(targetContext())
        val prefs = AddonPrefs(targetContext())

        val device = launchApp()
        clickDesc(device, ADDONS_DESC)
        waitText(device, BETA_NAME)
        clickNearestToAnchor(device, By.text(DETAILS_BUTTON), waitDesc(device, "Remove $BETA_NAME"), "Beta Details")

        // 1. Verify JS addon detail identity, error card, and Account section.
        waitText(device, BETA_NAME)
        waitText(device, "Manifest: js:$BETA_ADDON_ID")
        waitText(device, "Version: $BETA_VERSION")
        waitText(device, BETA_LAST_ERROR)

        // 2. Copy diagnostics redacts every stored secret (cookie & username).
        clickText(device, COPY_DIAGNOSTICS)
        waitUntil(message = "JS addon diagnostics never reached clipboard") {
            val clip = readClipboardText().orEmpty()
            clip.contains("UniFlix diagnostics") && clip.contains("Plugin ID: $BETA_ADDON_ID")
        }
        val jsDiag = readClipboardText().orEmpty()
        assertTrue(jsDiag.contains("Plugin version: $BETA_VERSION"))
        assertTrue(jsDiag.contains("Plugin type: js"))
        assertTrue(jsDiag.contains("Signed in: true"))
        assertTrue(jsDiag.contains("•••"))
        assertFalse("cookie leaked into diagnostics", jsDiag.contains(BETA_SECRET_COOKIE))
        assertFalse("username leaked into diagnostics", jsDiag.contains(BETA_SECRET_USER))

        // 3. Offline QuickJS probe Test succeeds and clears lastError.
        clickText(device, TEST_BUTTON)
        waitGone(device, By.text(BETA_LAST_ERROR), BETA_LAST_ERROR)
        waitUntil(message = "JS addon lastError not cleared by probe Test") {
            runBlocking { repo.addonById(betaDbId)?.lastError == null }
        }

        // 4. Enable & Default toggles on JS addon detail.
        clickText(device, DEFAULT_ADDON_LABEL)
        waitUntil(message = "JS addon default not set") {
            runBlocking { prefs.defaultAddonDbId.first() == betaDbId }
        }
        clickText(device, ENABLED_LABEL)
        waitUntil(message = "JS addon disable did not also clear default") {
            runBlocking { repo.addonById(betaDbId)?.enabled == false && prefs.defaultAddonDbId.first() == null }
        }
        clickText(device, ENABLED_LABEL)
        waitUntil(message = "JS addon not re-enabled") {
            runBlocking { repo.addonById(betaDbId)?.enabled == true }
        }

        // 5. Sign out clears session keys -> flips Signed in -> Not signed in.
        scrollToText(device, ACCOUNT_HEADING)
        waitText(device, SIGNED_IN)
        clickCenter(device, scrollToText(device, SIGN_OUT))
        waitGone(device, By.text(SIGN_OUT), SIGN_OUT)
        scrollUpToText(device, NOT_SIGNED_IN)
        assertFalse(
            "Sign in must be disabled while password is blank",
            scrollToButtonByText(device, SIGN_IN).isEnabled,
        )

        // 6. Sign in via QuickJS login() -> flips back to Signed in + Sign out.
        fillFieldForLabel(device, PASSWORD_LABEL, BETA_SECRET_PASSWORD)
        val signInBtn = scrollToButtonByText(device, SIGN_IN)
        assertTrue("Sign in must be enabled once username and password are set", signInBtn.isEnabled)
        clickCenter(device, signInBtn)
        waitText(device, SIGN_OUT)
        scrollUpToText(device, SIGNED_IN)

        // 7. Advanced settings heading + Remove addon pops back to AddonsScreen.
        scrollToText(device, ADVANCED_SETTINGS_HEADING)
        clickCenter(device, scrollToText(device, REMOVE_ADDON))
        waitText(device, ADDONS_TITLE)
        waitGone(device, By.text(BETA_NAME), BETA_NAME)

        // 8. Netflix JS addon detail exposes the Netflix viewableId field.
        waitText(device, NETFLIX_NAME)
        clickNearestToAnchor(
            device,
            By.text(DETAILS_BUTTON),
            waitDesc(device, "Remove $NETFLIX_NAME"),
            "Netflix Details",
        )
        waitText(device, NETFLIX_NAME)
        scrollToText(device, NETFLIX_EXPERIMENTAL)
        scrollToText(device, NETFLIX_TITLE_ID)
        scrollUpToText(device, ENABLED_LABEL)
        device.pressBack()
        waitText(device, ADDONS_TITLE)
        assertEquals(packageName(), device.currentPackageName)
    }

    private companion object {
        const val ADDONS_TITLE = "Stream addons"
        const val NO_ADDONS_YET = "No stream addons installed."
        const val ADD_ADDON = "Add addon"
        const val IMPORT_JS = "Import .js"
        const val REFRESH_ALL_DESC = "Refresh all add-ons"
        const val IMPORT_JS_DESC = "Import JavaScript plugin"
        const val ADD_STREAM_ADDON = "Add stream addon"
        const val ADDON_URL_EXAMPLE = "Example: https://example.com/manifest.json"
        const val IMPORT_JS_INSTEAD = "Import .js plugin instead"
        const val ADD_BUTTON = "Add"
        const val CANCEL_BUTTON = "Cancel"
        const val INVALID_URL = "not-a-url"
        const val INSECURE_URL = "http://example.com/manifest.json"
        const val UNREACHABLE_URL = "https://missing.example.test/manifest.json"
        const val DETAILS_BUTTON = "Details"
        const val SET_DEFAULT_DESC = "Set as default addon"
        const val CLEAR_DEFAULT_DESC = "Clear default addon"
        const val ENABLED_LABEL = "Enabled"
        const val DEFAULT_ADDON_LABEL = "Default addon"
        const val COPY_DIAGNOSTICS = "Copy diagnostics"
        const val TEST_BUTTON = "Test"
        const val REFRESH_MANIFEST = "Refresh manifest"
        const val ADDON_SETTINGS_HEADING = "Addon settings (JSON)"
        const val ADVANCED_SETTINGS_HEADING = "Advanced settings (JSON)"
        const val SETTINGS_JSON_LABEL = "Settings JSON"
        const val SAVE_SETTINGS = "Save settings"
        const val REMOVE_ADDON = "Remove addon"
        const val ACCOUNT_HEADING = "Account"
        const val SIGNED_IN = "Signed in"
        const val NOT_SIGNED_IN = "Not signed in"
        const val SIGN_IN = "Sign in"
        const val SIGN_OUT = "Sign out"
        const val PASSWORD_LABEL = "Password"
        const val NETFLIX_EXPERIMENTAL = "Netflix (experimental)"
        const val NETFLIX_TITLE_ID = "Netflix title ID (viewableId)"
        const val URL_INITIAL_ERROR = "Previous probe failure"
        const val UPDATED_CONFIG_JSON = """{"region":"US"}"""
    }
}
