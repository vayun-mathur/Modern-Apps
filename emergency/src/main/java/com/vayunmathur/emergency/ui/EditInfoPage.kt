package com.vayunmathur.emergency.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.emergency.R
import com.vayunmathur.emergency.platform.EmergencyViewModel
import com.vayunmathur.emergency.platform.HealthConnectMedical
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.rememberMessenger

private const val TAG = "EditInfoPage"

/**
 * Binds [EmergencyViewModel] to [EditInfoScreen], owning the pick and permission launchers.
 *
 * Answers `android.settings.EDIT_EMERGENCY_INFO` like GrapheneOS's EditInfoActivity.
 * Every external activity launch is guarded against [ActivityNotFoundException] and
 * [SecurityException], logging the failure and surfacing feedback through the shared messenger.
 */
@Composable
fun EditInfoPage(viewModel: EmergencyViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val messenger = rememberMessenger()
    val failPickerText = stringResource(R.string.fail_open_contact_picker)
    val failHealthText = stringResource(R.string.fail_open_health_connect)
    val failPermissionText = stringResource(R.string.fail_request_permission)

    val pickContact =
        rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            result.data?.data?.let { viewModel.addContact(it) }
        }
    val pickOwner =
        rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            result.data?.data?.let { viewModel.pickOwner(it) }
        }
    val requestContacts =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { granted ->
            if (granted) viewModel.refresh()
        }
    val requestHealth =
        rememberLauncherForActivityResult(
            PermissionController.createRequestPermissionResultContract(),
        ) { viewModel.refreshHealthConnect() }

    val gatePick = { open: () -> Unit ->
        if (state.hasContactsAccess) {
            open()
        } else {
            try {
                requestContacts.launch(Manifest.permission.READ_CONTACTS)
            } catch (e: ActivityNotFoundException) {
                Log.error(TAG, "no activity to request READ_CONTACTS permission", e)
                messenger.show(failPermissionText)
            } catch (e: SecurityException) {
                Log.error(TAG, "refused READ_CONTACTS permission request", e)
                messenger.show(failPermissionText)
            }
        }
    }
    EditInfoScreen(
        state = state,
        actions = viewModel,
        onPickContact = {
            gatePick {
                try {
                    pickContact.launch(
                        Intent(
                            Intent.ACTION_PICK,
                            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                        ),
                    )
                } catch (e: ActivityNotFoundException) {
                    Log.error(TAG, "no activity to pick emergency contact", e)
                    messenger.show(failPickerText)
                } catch (e: SecurityException) {
                    Log.error(TAG, "refused emergency contact picker launch", e)
                    messenger.show(failPickerText)
                }
            }
        },
        onPickOwner = {
            gatePick {
                try {
                    pickOwner.launch(
                        Intent(
                            Intent.ACTION_PICK,
                            ContactsContract.Contacts.CONTENT_URI,
                        ),
                    )
                } catch (e: ActivityNotFoundException) {
                    Log.error(TAG, "no activity to pick owner contact", e)
                    messenger.show(failPickerText)
                } catch (e: SecurityException) {
                    Log.error(TAG, "refused owner contact picker launch", e)
                    messenger.show(failPickerText)
                }
            }
        },
        onConnectHealth = {
            try {
                requestHealth.launch(HealthConnectMedical.PERMISSIONS)
            } catch (e: ActivityNotFoundException) {
                Log.error(TAG, "no activity to request Health Connect permissions", e)
                messenger.show(failHealthText)
            } catch (e: SecurityException) {
                Log.error(TAG, "refused Health Connect permissions launch", e)
                messenger.show(failHealthText)
            }
        },
    )
}
