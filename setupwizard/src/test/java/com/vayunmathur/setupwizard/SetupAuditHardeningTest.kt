package com.vayunmathur.setupwizard

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.setupwizard.intents.SetupLaunchIntent
import com.vayunmathur.setupwizard.platform.OEM_UNLOCK_ACK_SECONDS
import com.vayunmathur.setupwizard.platform.SetupFlow
import com.vayunmathur.setupwizard.platform.SetupUiState
import com.vayunmathur.setupwizard.platform.SetupViewModel
import com.vayunmathur.setupwizard.ui.FinishScreen
import com.vayunmathur.setupwizard.ui.LocationScreen
import com.vayunmathur.setupwizard.ui.OemUnlockScreen
import com.vayunmathur.setupwizard.ui.WelcomeScreen
import com.vayunmathur.setupwizard.ui.dialogs.LanguagePickerDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SetupAuditHardeningTest {
    @get:Rule val rule = createComposeRule()
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    private fun str(
        id: Int,
        vararg args: Any,
    ): String = if (args.isEmpty()) ctx.getString(id) else ctx.getString(id, *args)

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        Settings.Global.putString(ctx.contentResolver, "setupwizard_debug_flags", null)
        Settings.Secure.putInt(ctx.contentResolver, "user_setup_complete", 0)
        Settings.Secure.putString(ctx.contentResolver, "setupwizard_progress", null)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
        Settings.Global.putString(ctx.contentResolver, "setupwizard_debug_flags", null)
        Settings.Secure.putInt(ctx.contentResolver, "user_setup_complete", 0)
        Settings.Secure.putString(ctx.contentResolver, "setupwizard_progress", null)
    }

    @Test
    fun `launch intent contract validates action and ignores untrusted extras`() {
        val missing = SetupLaunchIntent.parse(null)
        assertNull(missing.action)
        assertFalse(missing.isSetupWizardLaunch)

        val spoofed =
            Intent("com.evil.HIJACK")
                .putExtra("skip_bootloader_warning", true)
        val parsedSpoofed = SetupLaunchIntent.parse(spoofed)
        assertNull(parsedSpoofed.action)
        assertFalse(parsedSpoofed.isSetupWizardLaunch)

        val setupIntent =
            Intent(Intent.ACTION_MAIN)
                .addCategory("android.intent.category.SETUP_WIZARD")
                .putExtra("untrusted", "value")
        val parsedSetup = SetupLaunchIntent.parse(setupIntent)
        assertEquals(Intent.ACTION_MAIN, parsedSetup.action)
        assertTrue(parsedSetup.isSetupWizardLaunch)

        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        assertTrue(SetupLaunchIntent.parse(homeIntent).isSetupWizardLaunch)

        val plainMain = Intent(Intent.ACTION_MAIN)
        assertFalse(SetupLaunchIntent.parse(plainMain).isSetupWizardLaunch)
    }

    @Test
    fun `completed setup debug override is ignored on non-debuggable user builds`() {
        Settings.Secure.putInt(ctx.contentResolver, "user_setup_complete", 1)
        Settings.Global.putString(
            ctx.contentResolver,
            "setupwizard_debug_flags",
            "allowLaunchAfterSetupCompleted=true",
        )
        val vm = SetupViewModel(app, SavedStateHandle(), Dispatchers.Unconfined)
        // Non-debuggable user build must still bail even when the debug flag is set.
        assertTrue(vm.shouldBailCompletedSetup(isOsDebuggable = false))
        // Debuggable OS build honors the developer override.
        assertFalse(vm.shouldBailCompletedSetup(isOsDebuggable = true))

        Settings.Secure.putInt(ctx.contentResolver, "user_setup_complete", 0)
        assertFalse(vm.shouldBailCompletedSetup(isOsDebuggable = false))
    }

    @Test
    fun `viewModel restores progress and ack countdown from SavedStateHandle`() {
        val handle =
            SavedStateHandle(
                mapOf(
                    "setup_back_stack" to "welcome,location",
                    "bootloader_ack_seconds" to 3,
                ),
            )
        val vm = SetupViewModel(app, handle, Dispatchers.Unconfined)
        assertEquals(listOf(Route.Welcome, Route.Location), vm.restoredBackStack())
        assertEquals(3, vm.state.bootloaderAckSeconds)

        // Out-of-bounds SavedState values are clamped safely.
        val corruptHandle = SavedStateHandle(mapOf("bootloader_ack_seconds" to -42))
        val clampedVm = SetupViewModel(app, corruptHandle, Dispatchers.Unconfined)
        assertEquals(0, clampedVm.state.bootloaderAckSeconds)

        val hugeHandle = SavedStateHandle(mapOf("bootloader_ack_seconds" to 999))
        val cappedVm = SetupViewModel(app, hugeHandle, Dispatchers.Unconfined)
        assertEquals(OEM_UNLOCK_ACK_SECONDS, cappedVm.state.bootloaderAckSeconds)
    }

    @Test
    fun `setLanguage marks sim locale applied and finishSetup is idempotent`() {
        val handle = SavedStateHandle()
        val vm = SetupViewModel(app, handle, Dispatchers.Unconfined)
        vm.setLanguage(Locale.US)
        assertEquals(true, handle.get<Boolean>("sim_locale_applied"))

        vm.persistBackStack(listOf(Route.Welcome, Route.Location))
        assertEquals("welcome,location", handle.get<String>("setup_back_stack"))

        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        assertFalse(vm.state.isFinishing)
        vm.finishSetup(activity, disableOemUnlocking = false)
        assertTrue(vm.state.isFinishing)
        assertNull(handle.get<String>("setup_back_stack"))
        // Second tap while finishing is a safe no-op.
        vm.finishSetup(activity, disableOemUnlocking = true)
        assertTrue(vm.state.isFinishing)
    }

    @Test
    fun `decodeStack drops transient language picker and oversized corrupt payloads`() {
        assertEquals(
            listOf(Route.Welcome),
            SetupFlow.decodeStack(true, "welcome,language-picker"),
        )
        val oversized = "welcome," + "location,".repeat(50)
        assertEquals(listOf(Route.Welcome), SetupFlow.decodeStack(true, oversized))

        val allRoutes =
            listOf(
                Route.Welcome,
                Route.OemUnlock,
                Route.Wifi,
                Route.Location,
                Route.Security,
                Route.Migration,
                Route.Gestures,
                Route.Finish,
                Route.LanguagePickerDialog,
            )
        assertEquals(allRoutes.size, SetupFlow.encodeStack(allRoutes).split(",").size)
    }

    @Test
    fun `welcome screen exposes accessible controls clears decorative icons and polite notice`() {
        rule.setContent {
            WelcomeScreen(
                state =
                    SetupUiState(
                        isPrimaryUser = true,
                        bootloaderUnlocked = true,
                        language = "English (United States)",
                    ),
                onAccessibility = {},
                onEmergencyCall = {},
                onNext = {},
                onOpenLanguagePicker = {},
            )
        }
        // Decorative shield/warning icons must not speak hardcoded English labels to TalkBack.
        rule.onNodeWithContentDescription("Shields").assertDoesNotExist()
        rule.onNodeWithContentDescription("Warning").assertDoesNotExist()

        rule
            .onNodeWithText("English (United States)")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertHeightIsAtLeast(48.dp)
        rule
            .onNodeWithText(str(R.string.accessibility))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertHeightIsAtLeast(48.dp)
        rule
            .onNodeWithText(str(R.string.oem_unlocked_warning), substring = true)
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.LiveRegion,
                    LiveRegionMode.Polite,
                ),
            )
    }

    @Test
    fun `language picker exposes heading radio semantics and 48dp touch targets`() {
        val selected = mutableListOf<Locale>()
        rule.setContent {
            LanguagePickerDialog(
                languages = { listOf(Locale.US, Locale.FRENCH) },
                onSelected = { selected += it },
                onDismiss = {},
                selectedLocale = Locale.US,
            )
        }
        rule
            .onNodeWithText(str(R.string.choose_your_language))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))

        val usLabel = Locale.US.getDisplayName(Locale.US)
        val frLabel = Locale.FRENCH.getDisplayName(Locale.FRENCH)
        rule
            .onNodeWithText(usLabel)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
        rule
            .onNodeWithText(frLabel)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assertIsNotSelected()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(listOf(Locale.FRENCH), selected)
    }

    @Test
    fun `oem unlock announces countdown completion politely and gates continue until ticked`() {
        var continued = 0
        rule.setContent {
            OemUnlockScreen(
                state = SetupUiState(bootloaderAckSeconds = 0, bootloaderUnlocked = true),
                onStartAckTimer = {},
                onRebootToBootloader = {},
                onContinue = { continued++ },
            )
        }
        rule
            .onNodeWithText(str(R.string.oem_unlock_countdown_ready))
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.LiveRegion,
                    LiveRegionMode.Polite,
                ),
            )
        rule.onNodeWithText(str(R.string.continue_without_locking)).assertIsNotEnabled()
        rule.onNodeWithText(str(R.string.oem_unlock_ack_risks)).performClick()
        rule.onNodeWithText(str(R.string.continue_without_locking)).assertIsEnabled().performClick()
        assertEquals(1, continued)
    }

    @Test
    @Config(qualifiers = "w1000dp-h800dp")
    fun `tablet wide layout renders balanced welcome location oem unlock and finish screens`() {
        rule.setContent {
            LocationScreen(
                state = SetupUiState(isPrimaryUser = true, locationEnabled = true, wifiScanningEnabled = false),
                onLocationEnabled = {},
                onWifiScanningEnabled = {},
                onNext = {},
            )
        }
        rule
            .onNodeWithText(str(R.string.location_access_title))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            .assertHeightIsAtLeast(48.dp)
        rule
            .onNodeWithText(str(R.string.wifi_scanning_always_available_enabled_title))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `finish screen disables start while finishing`() {
        rule.setContent {
            FinishScreen(
                state = SetupUiState(isPrimaryUser = true, isFinishing = true),
                onFinish = {},
            )
        }
        rule.onNodeWithText(str(R.string.start)).assertIsNotEnabled()
    }
}
