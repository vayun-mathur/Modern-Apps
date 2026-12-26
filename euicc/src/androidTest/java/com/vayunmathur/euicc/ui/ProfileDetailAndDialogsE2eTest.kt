package com.vayunmathur.euicc.ui

import android.content.ClipboardManager
import androidx.compose.runtime.mutableStateOf
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.euicc.R
import com.vayunmathur.euicc.Route
import com.vayunmathur.euicc.intents.EuiccIntentContract
import com.vayunmathur.euicc.platform.EuiccScreenState
import com.vayunmathur.euicc.ui.dialogs.DisableProfileDialogContent
import com.vayunmathur.euicc.ui.dialogs.EidDialog
import com.vayunmathur.euicc.ui.dialogs.EnableProfileDialogContent
import com.vayunmathur.euicc.ui.dialogs.EraseProfileDialogContent
import com.vayunmathur.euicc.ui.dialogs.RenameDialog
import com.vayunmathur.library.util.NavBackStack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Deterministic on-device E2E coverage for `ProfileDetailScreen` (enabled,
 * disabled, no-provider, missing-profile) and all five profile/device dialogs:
 * `EidDialog`, `RenameDialog`, `EnableProfileDialogContent`,
 * `DisableProfileDialogContent`, and `EraseProfileDialogContent`.
 */
@RunWith(AndroidJUnit4::class)
class ProfileDetailAndDialogsE2eTest {
    @Test
    fun profileDetail_enabledProfile_displaysFieldsAndPushesRenameDisableErase() {
        val profile = EuiccE2eSupport.ENABLED_PROFILE
        val backStack = NavBackStack<Route>(arrayOf(Route.Home, Route.ProfileDetail(profile.iccid)))
        val state = EuiccScreenState(loading = false, profiles = listOf(profile))

        EuiccE2eSupport.withComposeHost(
            content = {
                ProfileDetailScreen(
                    iccid = profile.iccid,
                    state = state,
                    backStack = backStack,
                )
            },
        ) {
            EuiccE2eSupport.waitText(profile.displayName)
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.profile_status))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.profile_status_enabled))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.profile_provider))
            EuiccE2eSupport.waitText(profile.serviceProvider)
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.profile_iccid))
            EuiccE2eSupport.waitText(profile.iccidDisplay)
            assertNull(
                "Enabled profile must not offer Enable action",
                EuiccE2eSupport.device.findObject(By.text(EuiccE2eSupport.str(R.string.enable_profile_title))),
            )

            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.rename))
            assertEquals(Route.RenameProfileDialog(profile.iccid), backStack.last())
            backStack.pop()

            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.disable_profile_title))
            assertEquals(Route.DisableProfileDialog(profile.iccid), backStack.last())
            backStack.pop()

            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.erase_sim_confirm_button))
            assertEquals(Route.EraseProfileDialog(profile.iccid), backStack.last())
            backStack.pop()

            EuiccE2eSupport.clickDesc(EuiccE2eSupport.DESC_BACK)
            assertEquals(Route.Home, backStack.last())
        }
    }

    @Test
    fun profileDetail_disabledProfileWithoutProvider_hidesProviderAndPushesEnable() {
        val profile = EuiccE2eSupport.FALLBACK_PROFILE
        val backStack = NavBackStack<Route>(arrayOf(Route.Home, Route.ProfileDetail(profile.iccid)))
        val state = EuiccScreenState(loading = false, profiles = listOf(profile))

        EuiccE2eSupport.withComposeHost(
            content = {
                ProfileDetailScreen(
                    iccid = profile.iccid,
                    state = state,
                    backStack = backStack,
                )
            },
        ) {
            EuiccE2eSupport.waitText("•••• 9999")
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.profile_status_disabled))
            EuiccE2eSupport.waitText(profile.iccidDisplay)
            assertNull(
                "Blank provider row must be omitted",
                EuiccE2eSupport.device.findObject(By.text(EuiccE2eSupport.str(R.string.profile_provider))),
            )
            assertNull(
                "Disabled profile must not offer Disable action",
                EuiccE2eSupport.device.findObject(By.text(EuiccE2eSupport.str(R.string.disable_profile_title))),
            )

            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.enable_profile_title))
            assertEquals(Route.EnableProfileDialog(profile.iccid), backStack.last())
        }
    }

    @Test
    fun profileDetail_missingProfile_holdsWhileLoadingAndPopsWhenSettled() {
        val missingIccid = "98019999999999999999"
        val backStack = NavBackStack<Route>(arrayOf(Route.Home, Route.ProfileDetail(missingIccid)))
        val screenState = mutableStateOf(EuiccScreenState(loading = true, profiles = emptyList()))

        EuiccE2eSupport.withComposeHost(
            content = {
                ProfileDetailScreen(
                    iccid = missingIccid,
                    state = screenState.value,
                    backStack = backStack,
                )
            },
        ) {
            EuiccE2eSupport.waitDesc(EuiccE2eSupport.DESC_BACK)
            assertEquals(Route.ProfileDetail(missingIccid), backStack.last())

            EuiccE2eSupport.instrumentation.runOnMainSync {
                screenState.value = EuiccScreenState(loading = false, profiles = emptyList())
            }
            EuiccE2eSupport.waitCondition("missing profile detail must pop once loading finishes") {
                backStack.last() == Route.Home
            }
        }
    }

    @Test
    fun eidDialog_displaysQrAndGroupedDigits_copyCopiesToClipboardAndDoneDismisses() {
        val showDialog = mutableStateOf(true)
        var dismissals = 0

        EuiccE2eSupport.withComposeHost(
            content = {
                if (showDialog.value) {
                    EidDialog(
                        eid = EuiccE2eSupport.FIXED_EID,
                        onDismiss = {
                            dismissals++
                            showDialog.value = false
                        },
                    )
                }
            },
        ) { activity ->
            val title = EuiccE2eSupport.str(R.string.eid_qr_code_dialog_title)
            EuiccE2eSupport.waitText(title)
            EuiccE2eSupport.waitDesc(EuiccE2eSupport.str(R.string.eid_qr_content_description))
            EuiccE2eSupport.waitText(EuiccE2eSupport.FIXED_EID_GROUPED)

            // Copy writes exact raw EID to clipboard and dismisses the dialog.
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.copy))
            EuiccE2eSupport.waitGone(title)
            assertEquals(1, dismissals)

            var copied: String? = null
            EuiccE2eSupport.instrumentation.runOnMainSync {
                val cm = activity.getSystemService(ClipboardManager::class.java)
                val clip = cm?.primaryClip
                val item = clip?.getItemAt(0)
                copied = item?.text?.toString()
            }
            assertEquals(EuiccE2eSupport.FIXED_EID, copied)

            // Reopen and dismiss via Done.
            EuiccE2eSupport.instrumentation.runOnMainSync { showDialog.value = true }
            EuiccE2eSupport.waitText(title)
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.done))
            EuiccE2eSupport.waitGone(title)
            assertEquals(2, dismissals)
        }
    }

    @Test
    fun renameDialog_validatesBlankTrimsOnSaveAndCancelDiscards() {
        val showDialog = mutableStateOf(true)
        var savedName: String? = null
        var dismissals = 0

        EuiccE2eSupport.withComposeHost(
            content = {
                if (showDialog.value) {
                    RenameDialog(
                        profile = EuiccE2eSupport.ENABLED_PROFILE,
                        onConfirm = { name ->
                            savedName = name
                            showDialog.value = false
                        },
                        onDismiss = {
                            dismissals++
                            showDialog.value = false
                        },
                    )
                }
            },
        ) {
            val title = EuiccE2eSupport.str(R.string.rename_profile_title)
            val saveLabel = EuiccE2eSupport.str(R.string.save)
            EuiccE2eSupport.waitText(title)
            EuiccE2eSupport.waitText(EuiccE2eSupport.ENABLED_PROFILE.nickname)

            // Whitespace-only input disables Save.
            EuiccE2eSupport.fillField(0, "   ")
            EuiccE2eSupport.waitCondition("Save must disable for blank nickname") {
                val saveNode = EuiccE2eSupport.device.findObject(By.text(saveLabel))
                saveNode != null && !EuiccE2eSupport.isControlEnabled(saveNode)
            }

            // Valid padded input enables Save and trims on confirm.
            EuiccE2eSupport.fillField(0, "  Travel Primary  ")
            EuiccE2eSupport.waitCondition("Save must enable for non-blank nickname") {
                EuiccE2eSupport.isControlEnabled(EuiccE2eSupport.device.findObject(By.text(saveLabel)))
            }
            EuiccE2eSupport.clickText(saveLabel)
            EuiccE2eSupport.waitGone(title)
            assertEquals("Travel Primary", savedName)

            // Reopen, edit, and Cancel: discards edits without saving.
            savedName = null
            EuiccE2eSupport.instrumentation.runOnMainSync { showDialog.value = true }
            EuiccE2eSupport.waitText(title)
            EuiccE2eSupport.fillField(0, "Should Discard")
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.cancel))
            EuiccE2eSupport.waitGone(title)
            assertNull(savedName)
            assertEquals(1, dismissals)

            // Verify IPC nickname length bound and control-char stripping.
            val oversized = "A".repeat(EuiccIntentContract.MAX_NICKNAME_LENGTH + 10) + "\u0007"
            val sanitized = EuiccIntentContract.sanitizeNickname(oversized)
            assertEquals(EuiccIntentContract.MAX_NICKNAME_LENGTH, sanitized.length)
            assertFalse(sanitized.contains('\u0007'))
        }
    }

    @Test
    fun enableProfileDialog_withAndWithoutCurrentCarrier_confirmsAndCancels() {
        val showDialog = mutableStateOf(true)
        val currentCarrier = mutableStateOf<String?>(EuiccE2eSupport.ENABLED_PROFILE.displayName)
        var confirms = 0
        var dismissals = 0

        EuiccE2eSupport.withComposeHost(
            content = {
                if (showDialog.value) {
                    EnableProfileDialogContent(
                        profileLabel = EuiccE2eSupport.DISABLED_PROFILE.displayName,
                        currentLabel = currentCarrier.value,
                        onConfirm = { confirms++ },
                        onDismiss = {
                            dismissals++
                            showDialog.value = false
                        },
                    )
                }
            },
        ) {
            val title = EuiccE2eSupport.str(R.string.enable_carrier_dialog_title)
            EuiccE2eSupport.waitText(title)
            EuiccE2eSupport.waitText(
                EuiccE2eSupport.str(
                    R.string.enable_carrier_dialog_text,
                    EuiccE2eSupport.DISABLED_PROFILE.displayName,
                    EuiccE2eSupport.ENABLED_PROFILE.displayName,
                ),
            )

            // Cancel dismisses without confirming.
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.cancel))
            EuiccE2eSupport.waitGone(title)
            assertEquals(0, confirms)
            assertEquals(1, dismissals)

            // Reopen with no active carrier -> uses no-current wording and confirms.
            EuiccE2eSupport.instrumentation.runOnMainSync {
                currentCarrier.value = null
                showDialog.value = true
            }
            EuiccE2eSupport.waitText(title)
            EuiccE2eSupport.waitText(
                EuiccE2eSupport.str(
                    R.string.enable_carrier_dialog_text_no_current,
                    EuiccE2eSupport.DISABLED_PROFILE.displayName,
                ),
            )
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.enable_profile_title))
            EuiccE2eSupport.waitGone(title)
            assertEquals(1, confirms)
            assertEquals(2, dismissals)
        }
    }

    @Test
    fun disableProfileDialog_confirmsAndCancels() {
        val showDialog = mutableStateOf(true)
        var confirms = 0
        var dismissals = 0

        EuiccE2eSupport.withComposeHost(
            content = {
                if (showDialog.value) {
                    DisableProfileDialogContent(
                        profileLabel = EuiccE2eSupport.ENABLED_PROFILE.displayName,
                        onConfirm = { confirms++ },
                        onDismiss = {
                            dismissals++
                            showDialog.value = false
                        },
                    )
                }
            },
        ) {
            val title = EuiccE2eSupport.str(R.string.disable_carrier_dialog_title)
            EuiccE2eSupport.waitText(title)
            EuiccE2eSupport.waitText(
                EuiccE2eSupport.str(
                    R.string.disable_carrier_dialog_text,
                    EuiccE2eSupport.ENABLED_PROFILE.displayName,
                ),
            )

            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.cancel))
            EuiccE2eSupport.waitGone(title)
            assertEquals(0, confirms)
            assertEquals(1, dismissals)

            EuiccE2eSupport.instrumentation.runOnMainSync { showDialog.value = true }
            EuiccE2eSupport.waitText(title)
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.disable_profile_title))
            EuiccE2eSupport.waitGone(title)
            assertEquals(1, confirms)
            assertEquals(2, dismissals)
        }
    }

    @Test
    fun eraseProfileDialog_displaysDestructiveWarning_confirmsAndCancels() {
        val showDialog = mutableStateOf(true)
        var confirms = 0
        var dismissals = 0
        val label = EuiccE2eSupport.ENABLED_PROFILE.displayName

        EuiccE2eSupport.withComposeHost(
            content = {
                if (showDialog.value) {
                    EraseProfileDialogContent(
                        profileLabel = label,
                        onConfirm = { confirms++ },
                        onDismiss = {
                            dismissals++
                            showDialog.value = false
                        },
                    )
                }
            },
        ) {
            val title = EuiccE2eSupport.str(R.string.erase_sim_dialog_title, label)
            EuiccE2eSupport.waitText(title)
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.erase_sim_dialog_text, label))

            // Cancel aborts destructive erase.
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.cancel))
            EuiccE2eSupport.waitGone(title)
            assertEquals(0, confirms)
            assertEquals(1, dismissals)

            // Confirm triggers erase callback and dismisses.
            EuiccE2eSupport.instrumentation.runOnMainSync { showDialog.value = true }
            EuiccE2eSupport.waitText(title)
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.erase_sim_confirm_button))
            EuiccE2eSupport.waitGone(title)
            assertEquals(1, confirms)
            assertEquals(2, dismissals)
        }
    }
}
