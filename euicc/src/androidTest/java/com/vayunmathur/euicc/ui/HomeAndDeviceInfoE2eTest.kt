package com.vayunmathur.euicc.ui

import androidx.compose.runtime.mutableStateOf
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.euicc.R
import com.vayunmathur.euicc.Route
import com.vayunmathur.euicc.data.EuiccInfo
import com.vayunmathur.euicc.platform.EuiccScreenState
import com.vayunmathur.library.util.NavBackStack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Deterministic on-device E2E coverage for `EuiccLoadingScreen`,
 * `EuiccHomeScreen` (populated, empty, no-hardware, permission-denied),
 * `EuiccDetailPlaceholder`, and `DeviceInfoScreen` (EID, SGP.22 version,
 * pending notifications, and unavailable/loading states).
 */
@RunWith(AndroidJUnit4::class)
class HomeAndDeviceInfoE2eTest {
    @Test
    fun loadingScreen_keepsHomeChromeWithDisabledActionsAndNoEmptyState() {
        EuiccE2eSupport.withComposeHost(
            content = { EuiccLoadingScreen() },
        ) {
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.app_name))
            assertFalse(
                "Add toolbar button must be disabled while loading",
                EuiccE2eSupport.isControlEnabled(EuiccE2eSupport.waitDesc(EuiccE2eSupport.DESC_ADD)),
            )
            assertFalse(
                "Refresh toolbar button must be disabled while loading",
                EuiccE2eSupport.isControlEnabled(EuiccE2eSupport.waitDesc(EuiccE2eSupport.DESC_REFRESH)),
            )
            assertNull(
                "Loading screen must never flash the empty-state setup prompt",
                EuiccE2eSupport.device.findObject(By.text(EuiccE2eSupport.str(R.string.no_profiles_title))),
            )
        }
    }

    @Test
    fun homeScreen_populatedProfiles_displaysSectionsNavigatesAndRefreshes() {
        val backStack = NavBackStack<Route>(arrayOf(Route.Home))
        var reloads = 0
        var addClicks = 0
        val state =
            EuiccScreenState(
                loading = false,
                eid = EuiccE2eSupport.FIXED_EID,
                info = EuiccInfo(svn = EuiccE2eSupport.FIXED_SVN),
                profiles =
                    listOf(
                        EuiccE2eSupport.ENABLED_PROFILE,
                        EuiccE2eSupport.DISABLED_PROFILE,
                        EuiccE2eSupport.FALLBACK_PROFILE,
                    ),
                notifications = listOf(EuiccE2eSupport.NOTIFICATION_INSTALL),
            )

        EuiccE2eSupport.withComposeHost(
            content = {
                EuiccHomeScreen(
                    state = state,
                    backStack = backStack,
                    onReload = { reloads++ },
                    onAddSim = { addClicks++ },
                )
            },
        ) {
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.app_name))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.esim_enabled))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.available_carriers))
            EuiccE2eSupport.waitTextContains(EuiccE2eSupport.ENABLED_PROFILE.displayName)
            EuiccE2eSupport.waitTextContains(EuiccE2eSupport.ENABLED_PROFILE.serviceProvider)
            EuiccE2eSupport.waitTextContains(EuiccE2eSupport.DISABLED_PROFILE.displayName)
            EuiccE2eSupport.waitTextContains("•••• 9999")

            // Profile row clicks push and replace the detail destination on the back stack.
            EuiccE2eSupport.clickTextContains(EuiccE2eSupport.ENABLED_PROFILE.displayName)
            assertEquals(Route.ProfileDetail(EuiccE2eSupport.ENABLED_PROFILE.iccid), backStack.last())

            EuiccE2eSupport.clickTextContains(EuiccE2eSupport.DISABLED_PROFILE.displayName)
            assertEquals(Route.ProfileDetail(EuiccE2eSupport.DISABLED_PROFILE.iccid), backStack.last())
            assertEquals(2, backStack.backStack.size)

            // Toolbar actions invoke Add SIM and Refresh callbacks.
            EuiccE2eSupport.clickDesc(EuiccE2eSupport.DESC_ADD)
            assertEquals(1, addClicks)
            EuiccE2eSupport.clickDesc(EuiccE2eSupport.DESC_REFRESH)
            assertEquals(1, reloads)

            // Footer action rows trigger Add SIM and Device Info navigation.
            EuiccE2eSupport.scrollToText(EuiccE2eSupport.str(R.string.device_info_title))
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.add_profile_title))
            assertEquals(2, addClicks)
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.device_info_title))
            assertEquals(Route.DeviceInfo, backStack.last())
        }
    }

    @Test
    fun homeScreen_emptyState_showsSetupPromptAndActions() {
        val backStack = NavBackStack<Route>(arrayOf(Route.Home))
        var addClicks = 0

        EuiccE2eSupport.withComposeHost(
            content = {
                EuiccHomeScreen(
                    state = EuiccScreenState(loading = false, error = null, profiles = emptyList()),
                    backStack = backStack,
                    onReload = {},
                    onAddSim = { addClicks++ },
                )
            },
        ) {
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.no_profiles_title))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.no_profiles_body))

            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.add_profile_title))
            assertEquals(1, addClicks)

            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.device_info_title))
            assertEquals(Route.DeviceInfo, backStack.last())
        }
    }

    @Test
    fun homeScreen_unavailableAndUnprivilegedErrorStates_showErrorNotEmptyPrompt() {
        val backStack = NavBackStack<Route>(arrayOf(Route.Home))
        var addClicks = 0
        val errorState =
            mutableStateOf(
                EuiccScreenState(
                    loading = false,
                    error = EuiccE2eSupport.str(R.string.euicc_unavailable),
                    profiles = emptyList(),
                ),
            )

        EuiccE2eSupport.withComposeHost(
            content = {
                EuiccHomeScreen(
                    state = errorState.value,
                    backStack = backStack,
                    onReload = {},
                    onAddSim = { addClicks++ },
                )
            },
        ) {
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.euicc_unavailable))
            assertNull(
                "Error state must not display empty setup prompt",
                EuiccE2eSupport.device.findObject(By.text(EuiccE2eSupport.str(R.string.no_profiles_title))),
            )

            // Transition to unprivileged permission-denied wording.
            val permissionError = "cannot read UICC card info - missing privileged permission"
            EuiccE2eSupport.instrumentation.runOnMainSync {
                errorState.value = EuiccScreenState(loading = false, error = permissionError)
            }
            EuiccE2eSupport.waitText(permissionError)
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.add_profile_title))
            assertEquals(1, addClicks)
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.device_info_title))
            assertEquals(Route.DeviceInfo, backStack.last())
        }
    }

    @Test
    fun detailPlaceholder_displaysGuidanceTriggersActionsAndRespectsLoading() {
        var addClicks = 0
        var deviceInfoClicks = 0
        val screenState =
            mutableStateOf(
                EuiccScreenState(
                    loading = false,
                    profiles = listOf(EuiccE2eSupport.ENABLED_PROFILE),
                ),
            )

        EuiccE2eSupport.withComposeHost(
            content = {
                EuiccDetailPlaceholder(
                    state = screenState.value,
                    onAddSim = { addClicks++ },
                    onDeviceInfo = { deviceInfoClicks++ },
                )
            },
        ) {
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.select_profile_title))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.select_profile_body))
            assertTrue(EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.add_profile_title)).isEnabled)

            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.add_profile_title))
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.device_info_title))
            assertEquals(1, addClicks)
            assertEquals(1, deviceInfoClicks)

            // While loading, Add SIM is disabled while Device Info stays accessible.
            EuiccE2eSupport.instrumentation.runOnMainSync {
                screenState.value = screenState.value.copy(loading = true)
            }
            EuiccE2eSupport.waitCondition("Add SIM button should disable while loading") {
                val addButton =
                    EuiccE2eSupport.device.findObject(
                        By.text(EuiccE2eSupport.str(R.string.add_profile_title)),
                    )
                addButton != null && !EuiccE2eSupport.isControlEnabled(addButton)
            }
            assertTrue(
                EuiccE2eSupport.isControlEnabled(
                    EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.device_info_title)),
                ),
            )
        }
    }

    @Test
    fun deviceInfoScreen_populatedEidVersionAndNotifications_triggersRemoveAndEidDialog() {
        val backStack = NavBackStack<Route>(arrayOf(Route.Home, Route.DeviceInfo))
        val removedSeqs = mutableListOf<Int>()
        val state =
            EuiccScreenState(
                loading = false,
                eid = EuiccE2eSupport.FIXED_EID,
                info = EuiccInfo(svn = EuiccE2eSupport.FIXED_SVN),
                notifications =
                    listOf(
                        EuiccE2eSupport.NOTIFICATION_INSTALL,
                        EuiccE2eSupport.NOTIFICATION_ENABLE,
                    ),
            )

        EuiccE2eSupport.withComposeHost(
            content = {
                DeviceInfoScreen(
                    state = state,
                    backStack = backStack,
                    onRemoveNotification = { removedSeqs += it },
                )
            },
        ) {
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.device_info_title))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.euicc_info_title))
            EuiccE2eSupport.waitTextContains(EuiccE2eSupport.FIXED_EID)
            EuiccE2eSupport.waitText(EuiccE2eSupport.FIXED_SVN)
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.notifications_title))
            EuiccE2eSupport.waitText(
                EuiccE2eSupport.str(
                    R.string.notification_title,
                    EuiccE2eSupport.NOTIFICATION_INSTALL.seqNumber,
                    EuiccE2eSupport.NOTIFICATION_INSTALL.operation,
                ),
            )
            EuiccE2eSupport.waitText(EuiccE2eSupport.NOTIFICATION_INSTALL.address)

            // Remove specific pending notifications via their accessible descriptions.
            val removeInstallDesc =
                EuiccE2eSupport.str(
                    R.string.remove_notification_description,
                    EuiccE2eSupport.NOTIFICATION_INSTALL.seqNumber,
                    EuiccE2eSupport.NOTIFICATION_INSTALL.operation,
                )
            val removeEnableDesc =
                EuiccE2eSupport.str(
                    R.string.remove_notification_description,
                    EuiccE2eSupport.NOTIFICATION_ENABLE.seqNumber,
                    EuiccE2eSupport.NOTIFICATION_ENABLE.operation,
                )
            EuiccE2eSupport.clickDesc(removeInstallDesc)
            EuiccE2eSupport.clickDesc(removeEnableDesc)
            assertEquals(
                listOf(
                    EuiccE2eSupport.NOTIFICATION_INSTALL.seqNumber,
                    EuiccE2eSupport.NOTIFICATION_ENABLE.seqNumber,
                ),
                removedSeqs,
            )

            // Clicking the EID row pushes Route.EidDialog with the exact EID.
            EuiccE2eSupport.clickTextContains(EuiccE2eSupport.FIXED_EID)
            assertEquals(Route.EidDialog(EuiccE2eSupport.FIXED_EID), backStack.last())
            backStack.pop()

            // Navigating back pops Route.DeviceInfo cleanly.
            EuiccE2eSupport.clickDesc(EuiccE2eSupport.DESC_BACK)
            assertEquals(Route.Home, backStack.last())
        }
    }

    @Test
    fun deviceInfoScreen_unavailableAndLoadingStates_showFallbacksAndDisableRemove() {
        val backStack = NavBackStack<Route>(arrayOf(Route.Home, Route.DeviceInfo))
        val screenState = mutableStateOf(EuiccScreenState(loading = false))

        EuiccE2eSupport.withComposeHost(
            content = {
                DeviceInfoScreen(
                    state = screenState.value,
                    backStack = backStack,
                    onRemoveNotification = {},
                )
            },
        ) {
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.eid_not_found))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.unknown))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.no_notifications))

            // Tapping disabled EID row does not push Route.EidDialog.
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.eid_number))
            assertEquals(Route.DeviceInfo, backStack.last())

            // Error + loading state renders error text and disables Remove.
            val removeInstallDesc =
                EuiccE2eSupport.str(
                    R.string.remove_notification_description,
                    EuiccE2eSupport.NOTIFICATION_INSTALL.seqNumber,
                    EuiccE2eSupport.NOTIFICATION_INSTALL.operation,
                )
            EuiccE2eSupport.instrumentation.runOnMainSync {
                screenState.value =
                    EuiccScreenState(
                        loading = true,
                        error = EuiccE2eSupport.str(R.string.operation_failed),
                        notifications = listOf(EuiccE2eSupport.NOTIFICATION_INSTALL),
                    )
            }
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.operation_failed))
            assertFalse(
                "Remove notification button must be disabled while loading",
                EuiccE2eSupport.isControlEnabled(EuiccE2eSupport.waitDesc(removeInstallDesc)),
            )
        }
    }
}
