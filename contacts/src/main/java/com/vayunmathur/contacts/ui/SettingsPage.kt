package com.vayunmathur.contacts.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.util.AppMessages
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Checkbox
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconArrowDropDown
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconDownload
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.IconNavigation
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OverflowMenu
import com.vayunmathur.library.ui.SettingsRadioRow
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isCompactHeight
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.vayunmathur.contacts.data.isDefaultLocalAccount
import com.vayunmathur.contacts.data.isLocalAccountType
import com.vayunmathur.contacts.domain.ContactSorting
import com.vayunmathur.contacts.platform.ContactAccount
import com.vayunmathur.contacts.platform.ContactViewModel
import com.vayunmathur.contacts.platform.setAccountVisibility
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.Route
import com.vayunmathur.contacts.ui.dialogs.DeleteAccountDialog
import com.vayunmathur.contacts.ui.dialogs.RenameAccountDialog
import com.vayunmathur.contacts.data.VcfUtils
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsPage(viewModel: ContactViewModel, backStack: NavBackStack<Route>) {
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val hiddenAccounts by viewModel.hiddenAccounts.collectAsStateWithLifecycle()
    val isCalendarSyncEnabled by viewModel.isCalendarSyncEnabled.collectAsStateWithLifecycle()
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val allContactsForExport by viewModel.allContactsForExport.collectAsStateWithLifecycle()
    val simLabels by viewModel.simAccountLabels.collectAsStateWithLifecycle()
    val simProfiles by viewModel.simProfiles.collectAsStateWithLifecycle()
    val simNumbersByAccount = remember(simProfiles) {
        simProfiles.mapNotNull { profile ->
            val phone = profile.phoneNumber?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            "${com.vayunmathur.contacts.data.SIM_ACCOUNT_TYPE}|${profile.accountName}" to
                formatPhoneNumber(phone)
        }.toMap()
    }

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val exportFailedMessage = stringResource(R.string.export_failed)

    val calendarPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val granted = permissions.entries.all { it.value }
        if (granted) {
            viewModel.setCalendarSyncEnabled(true)
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/vcard"),
        onResult = { uri ->
            uri?.let {
                val exportList = allContactsForExport.ifEmpty { contacts }
                val groupNames = groups.associate { g -> g.id to g.name }
                coroutineScope.launch {
                    // Broad catch is deliberate: export crosses provider, VCF
                    // encoding and document writes, and must log and notify rather
                    // than crash the settings screen.
                    @Suppress("TooGenericExceptionCaught")
                    try {
                        withContext(Dispatchers.IO) {
                            context.contentResolver.openOutputStream(it)?.use { outputStream ->
                                VcfUtils.exportContacts(exportList, outputStream, groupNames)
                            } ?: throw java.io.IOException("Failed to open output stream for $it")
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: java.io.FileNotFoundException) {
                        Log.error("SettingsPage", "Error exporting contacts", e)
                        AppMessages.show(exportFailedMessage)
                    } catch (e: SecurityException) {
                        Log.error("SettingsPage", "Error exporting contacts", e)
                        AppMessages.show(exportFailedMessage)
                    } catch (e: java.io.IOException) {
                        Log.error("SettingsPage", "Error exporting contacts", e)
                        AppMessages.show(exportFailedMessage)
                    } catch (e: Exception) {
                        Log.error("SettingsPage", "Error exporting contacts", e)
                        AppMessages.show(exportFailedMessage)
                    }
                }
            }
        }
    )

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            backStack.add(Route.ImportVcf(uris.map { it.toString() }))
        }
    }

    LazyListScaffold(
        horizontalPadding = 16.dp,
        floatingActionButton = {
            FloatingActionButton(onClick = { backStack.add(Route.AddAccountDialog) }) {
                IconAdd()
            }
        },
    ) {
            item {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Column(Modifier.widthIn(max = DesktopContentMaxWidth).fillMaxWidth()) {
                        Text(
                            text = stringResource(R.string.calendar_sync),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 8.dp).semantics { heading() }
                        )

                        val hasCalendarPermissions = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
                            .all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

                        // #537 RU overflow: Button was in trailingContent (horizontal Row) and
                        // clipped for long translations. Move it below the description in a
                        // vertical supportingContent Column so it wraps in any locale; Switch
                        // stays in trailingContent only when permission is granted.
                        ListItem(
                            content = { Text(stringResource(R.string.sync_contacts_calendar)) },
                            supportingContent = if (!hasCalendarPermissions) {
                                {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.padding(top = 4.dp)
                                    ) {
                                        Button(onClick = {
                                            calendarPermissionLauncher.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
                                        }) {
                                            Text(stringResource(R.string.grant_calendar_permissions))
                                        }
                                    }
                                }
                            } else null,
                            trailingContent = if (hasCalendarPermissions) {
                                {
                                    Switch(
                                        checked = isCalendarSyncEnabled,
                                        onCheckedChange = { enabled ->
                                            viewModel.setCalendarSyncEnabled(enabled)
                                        }
                                    )
                                }
                            } else null
                        )
                        HorizontalDivider()
                    }
                }
            }

            item {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Column(Modifier.widthIn(max = DesktopContentMaxWidth).fillMaxWidth()) {
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = stringResource(R.string.display),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 8.dp).semantics { heading() }
                        )
                        val showAccountLabels by viewModel.showAccountLabels.collectAsStateWithLifecycle()
                        SettingsSwitchRow(
                            title = stringResource(R.string.show_account_labels),
                            checked = showAccountLabels,
                            onCheckedChange = { viewModel.setShowAccountLabels(it) },
                        )
                        HorizontalDivider()
                        val sortMode by viewModel.sortMode.collectAsStateWithLifecycle()
                        Text(
                            text = stringResource(R.string.sort_by),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() }
                        )
                        SettingsRadioRow(
                            label = stringResource(R.string.first_name),
                            selected = sortMode == ContactSorting.ContactSortMode.FirstName,
                            onSelect = { viewModel.setSortMode(ContactSorting.ContactSortMode.FirstName) },
                        )
                        SettingsRadioRow(
                            label = stringResource(R.string.last_name),
                            selected = sortMode == ContactSorting.ContactSortMode.LastName,
                            onSelect = { viewModel.setSortMode(ContactSorting.ContactSortMode.LastName) },
                        )
                        HorizontalDivider()
                    }
                }
            }

            item {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Column(Modifier.widthIn(max = DesktopContentMaxWidth).fillMaxWidth()) {
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = stringResource(R.string.backup_and_export),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 8.dp).semantics { heading() }
                        )
                        SettingsRow(
                            title = stringResource(R.string.export_contacts),
                            onClick = { exportLauncher.launch("contacts.vcf") },
                            trailingContent = { IconDownload() },
                        )
                        HorizontalDivider()
                        SettingsRow(
                            title = stringResource(R.string.import_vcf_file),
                            onClick = {
                                importLauncher.launch(arrayOf(
                                    "text/vcard",
                                    "text/x-vcard",
                                    "text/directory",
                                    "application/vcard",
                                    "*/*"
                                ))
                            },
                            trailingContent = { IconArrowDropDown() },
                        )
                        HorizontalDivider()
                    }
                }
            }

            item {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Column(Modifier.widthIn(max = DesktopContentMaxWidth).fillMaxWidth()) {
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = stringResource(R.string.visible_accounts),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 8.dp).semantics { heading() }
                        )
                    }
                }
            }
            items(accounts, key = { "${it.type}|${it.name}" }) { account ->
                val key = "${account.type}|${account.name}"
                val encodedKey = com.vayunmathur.contacts.platform.encodeHiddenAccountKey(account.type, account.name)
                val legacyKey = account.name
                val isHidden = key in hiddenAccounts || encodedKey in hiddenAccounts || legacyKey in hiddenAccounts
                val isVisible = !isHidden
                val onDevice = stringResource(R.string.on_device)
                val simLabel = simLabels[key]
                val displayName = simLabel ?: account.name.ifEmpty { onDevice }
                // The on-device account has no type string: emitting a blank supporting
                // line leaves a gap and pushes the checkbox out of alignment (#800).
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Column(Modifier.widthIn(max = DesktopContentMaxWidth).fillMaxWidth()) {
                        SettingsRow(
                            title = displayName,
                            supportingText = simNumbersByAccount[key] ?: account.type.ifBlank { null },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (isLocalAccountType(account.type) &&
                                        !isDefaultLocalAccount(account.name, account.type)
                                    ) {
                                        OverflowMenu(icon = { IconMoreVert() }) {
                                            Item(
                                                text = stringResource(R.string.rename),
                                                leadingIcon = { IconEdit() },
                                                onClick = { backStack.add(Route.RenameAccountDialog(account.name, account.type)) }
                                            )
                                            Item(
                                                text = stringResource(R.string.delete),
                                                leadingIcon = { IconDelete() },
                                                onClick = { backStack.add(Route.DeleteAccountDialog(account.name, account.type)) }
                                            )
                                        }
                                    }
                                    Checkbox(
                                        checked = isVisible,
                                        onCheckedChange = { viewModel.setAccountVisibility(account, it) },
                                        modifier = Modifier.semantics { contentDescription = displayName },
                                    )
                                }
                            }
                        )
                        HorizontalDivider()
                    }
                }
            }
            item {
                // The tall FAB clearance is a portrait affordance; on short (landscape)
                // windows the scaffold's own bottom inset already clears the button.
                Spacer(modifier = Modifier.height(if (isCompactHeight()) 16.dp else 80.dp))
            }
    }

}
