package com.vayunmathur.emergency.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.emergency.R
import com.vayunmathur.emergency.data.AllergyCriticality
import com.vayunmathur.emergency.data.EmergencyInfo
import com.vayunmathur.emergency.data.ImportedAllergy
import com.vayunmathur.emergency.data.ImportedMedication
import com.vayunmathur.emergency.data.ORGAN_DONOR_NO
import com.vayunmathur.emergency.data.ORGAN_DONOR_YES
import com.vayunmathur.emergency.platform.EmergencyActions
import com.vayunmathur.emergency.platform.EmergencyUiState
import com.vayunmathur.emergency.platform.HealthConnectMedicalState
import com.vayunmathur.emergency.platform.SosActions
import com.vayunmathur.emergency.platform.SosUiState
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.Text

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Translation-context screenshots (`group = "translate"`) for `:emergency`.
 *
 * Covers non-store states (empty view, organ donor "No", severe allergy,
 * medications section, empty editor with inline error banners and contacts
 * permission prompt, contacts loading state, disabled SOS screen, and transient
 * launch-failure snackbars) so `git.maproj.org/translate` carries exact red-box
 * captures for every translatable UI string.
 */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-view-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90ViewEmpty() {
        DynamicTheme(darkTheme = true) {
            ViewInfoScreen(
                state =
                    EmergencyUiState(
                        info = EmergencyInfo(),
                        loading = false,
                        health = HealthConnectMedicalState(),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-view-donor-no-severe-meds", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91ViewDonorNoSevereMeds() {
        DynamicTheme(darkTheme = true) {
            ViewInfoScreen(
                state =
                    EmergencyUiState(
                        info =
                            EmergencyInfo(
                                name = "Sam Rivera",
                                organDonor = ORGAN_DONOR_NO,
                            ),
                        loading = false,
                        health =
                            HealthConnectMedicalState(
                                available = true,
                                granted = true,
                                allergies =
                                    listOf(
                                        ImportedAllergy(
                                            displayName = "Penicillin",
                                            criticality = AllergyCriticality.High,
                                            reaction = null,
                                        ),
                                    ),
                                medications =
                                    listOf(
                                        ImportedMedication("Salbutamol 100mcg inhaler"),
                                        ImportedMedication("Lisinopril 10mg"),
                                    ),
                            ),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-edit-empty-errors", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92EditEmptyErrors() {
        DynamicTheme(darkTheme = true) {
            EditInfoScreen(
                state =
                    EmergencyUiState(
                        info = EmergencyInfo(),
                        loading = false,
                        hasContactsAccess = false,
                        addFailed = true,
                        health =
                            HealthConnectMedicalState(
                                available = true,
                                granted = false,
                            ),
                        ownerPickFailed = true,
                    ),
                actions = EmergencyActions.Noop,
                onPickContact = {},
                onPickOwner = {},
                onConnectHealth = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-edit-contacts-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93EditContactsLoading() {
        DynamicTheme(darkTheme = true) {
            EditInfoScreen(
                state =
                    EmergencyUiState(
                        info =
                            EmergencyInfo(
                                name = "Sam Rivera",
                                address = "1 Main St",
                                bloodType = "O+",
                                organDonor = ORGAN_DONOR_NO,
                            ),
                        loading = true,
                        hasContactsAccess = true,
                        health =
                            HealthConnectMedicalState(
                                available = true,
                                granted = true,
                            ),
                    ),
                actions = EmergencyActions.Noop,
                onPickContact = {},
                onPickOwner = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-sos-disabled", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94SosDisabled() {
        DynamicTheme(darkTheme = true) {
            SosScreen(
                state =
                    SosUiState(
                        number = "911",
                        gestureEnabled = false,
                        loaded = true,
                    ),
                actions = SosActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-edit-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95EditSnackbars() {
        DynamicTheme(darkTheme = true) {
            Box(modifier = Modifier.fillMaxSize()) {
                EditInfoScreen(
                    state =
                        EmergencyUiState(
                            info =
                                EmergencyInfo(
                                    name = "Sam Rivera",
                                    address = "1 Main St",
                                    bloodType = "O+",
                                    organDonor = ORGAN_DONOR_YES,
                                ),
                            loading = false,
                            hasContactsAccess = true,
                            health =
                                HealthConnectMedicalState(
                                    available = true,
                                    granted = false,
                                ),
                        ),
                    actions = EmergencyActions.Noop,
                    onPickContact = {},
                    onPickOwner = {},
                    onConnectHealth = {},
                )
                Column(
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 56.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Snackbar { Text(stringResource(R.string.fail_open_contact_picker)) }
                    Snackbar { Text(stringResource(R.string.fail_open_health_connect)) }
                    Snackbar { Text(stringResource(R.string.fail_request_permission)) }
                }
            }
        }
    }
}
