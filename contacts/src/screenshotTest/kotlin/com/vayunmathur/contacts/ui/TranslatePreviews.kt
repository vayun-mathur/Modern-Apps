package com.vayunmathur.contacts.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.Route
import com.vayunmathur.contacts.data.Address
import com.vayunmathur.contacts.data.CDKEmail
import com.vayunmathur.contacts.data.CDKEvent
import com.vayunmathur.contacts.data.CDKNickname
import com.vayunmathur.contacts.data.CDKPhone
import com.vayunmathur.contacts.data.CDKStructuredPostal
import com.vayunmathur.contacts.data.Contact
import com.vayunmathur.contacts.data.ContactDetails
import com.vayunmathur.contacts.data.ContactGroup
import com.vayunmathur.contacts.data.Email
import com.vayunmathur.contacts.data.Event
import com.vayunmathur.contacts.data.Gender
import com.vayunmathur.contacts.data.GroupMembership
import com.vayunmathur.contacts.data.Name
import com.vayunmathur.contacts.data.NewContactRestriction
import com.vayunmathur.contacts.data.Nickname
import com.vayunmathur.contacts.data.Note
import com.vayunmathur.contacts.data.Organization
import com.vayunmathur.contacts.data.PhoneNumber
import com.vayunmathur.contacts.data.ProviderAccount
import com.vayunmathur.contacts.data.SIM_ACCOUNT_TYPE
import com.vayunmathur.contacts.platform.ContactAccount
import com.vayunmathur.contacts.platform.ContactDetailsUiState
import com.vayunmathur.contacts.platform.ContactListUiState
import com.vayunmathur.contacts.platform.ContactPlatforms
import com.vayunmathur.contacts.platform.ContactViewModel
import com.vayunmathur.contacts.platform.ContactsActions
import com.vayunmathur.contacts.platform.GroupsUiState
import com.vayunmathur.contacts.ui.dialogs.EventDatePickerDialog
import com.vayunmathur.contacts.ui.dialogs.MoveToAccountDialog
import com.vayunmathur.contacts.ui.dialogs.RenameGroupDialog
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.Checkbox
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconAddPhoto
import com.vayunmathur.library.ui.IconArrowDropDown
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconDownload
import com.vayunmathur.library.ui.IconGroup
import com.vayunmathur.library.ui.IconMove
import com.vayunmathur.library.ui.IconShare
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.PermissionWall
import com.vayunmathur.library.ui.RadioButton
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.SettingsRadioRow
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.TextInputDialog
import com.vayunmathur.library.ui.TopAppBar
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavResultRegistry
import com.vayunmathur.library.util.rememberNavBackStack
import kotlinx.datetime.LocalDate

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

private val CLOUD_RESTRICTION = NewContactRestriction(
    cloudAccount = ProviderAccount("alex@example.com", "com.google"),
)

private val SAMPLE_ACCOUNTS = listOf(
    ContactAccount("", ""),
    ContactAccount("Personal", "com.google"),
    ContactAccount("1", SIM_ACCOUNT_TYPE),
)

private val FRIENDS_GROUP = ContactGroup(2, "Friends")
private val FAMILY_GROUP = ContactGroup(1, "Family")

private fun sampleContact(
    id: Long,
    firstName: String,
    lastName: String,
    isFavorite: Boolean = false,
    accountType: String? = null,
    accountName: String? = null,
    phone: String? = null,
    email: String? = null,
    dates: List<Event> = emptyList(),
    genders: List<Gender> = emptyList(),
    simIndex: Long? = null,
) = Contact(
    id = id,
    accountType = accountType,
    accountName = accountName,
    isFavorite = isFavorite,
    details = ContactDetails(
        phoneNumbers = listOfNotNull(phone?.let { PhoneNumber(id * 10, it, CDKPhone.TYPE_MOBILE) }),
        emails = listOfNotNull(email?.let { Email(id * 10 + 1, it, CDKEmail.TYPE_HOME) }),
        addresses = emptyList(),
        dates = dates,
        photos = emptyList(),
        names = listOf(Name(id * 10 + 4, "", firstName, "", lastName, "")),
        orgs = listOf(Organization(id * 10 + 5, "")),
        notes = listOf(Note(id * 10 + 6, "")),
        nicknames = listOf(Nickname(id * 10 + 7, "", CDKNickname.TYPE_DEFAULT)),
        groups = emptyList(),
        genders = genders,
    ),
    simIndex = simIndex,
)

private fun syntheticAvatarBitmap(): Bitmap =
    Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
        eraseColor(0xFF4A6FA5.toInt())
    }

/**
 * Translator-only screenshots (`group = "translate"`) covering every UI string in
 * `contacts/src/main/res/values/strings.xml` that is not already captured by the store
 * listing shots in [MetadataPreviews].
 */
@OptIn(ExperimentalMaterial3Api::class)
class TranslatePreviews {

    @PreviewTest
    @Preview(name = "90-list-favorites-no-name", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90ListFavoritesAndNoName() {
        DynamicTheme(darkTheme = true) {
            val simLabel = stringResource(R.string.sim_slot_label, 1)
            ContactListScreen(
                state = ContactListUiState(
                    contacts = listOf(
                        sampleContact(1, "Aisha", "Rahman", isFavorite = true, phone = "+1 415 555 0102"),
                        sampleContact(2, "", "", phone = "+1 415 555 0199"),
                        sampleContact(
                            3,
                            "Ben",
                            "Carter",
                            accountType = SIM_ACCOUNT_TYPE,
                            accountName = "1",
                            phone = "+1 628 555 0119",
                        ),
                    ),
                    groups = listOf(FAMILY_GROUP, FRIENDS_GROUP),
                    showAccountLabels = true,
                    accountLabels = mapOf("${SIM_ACCOUNT_TYPE}|1" to simLabel),
                ),
                actions = ContactsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-list-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91ListEmpty() {
        DynamicTheme(darkTheme = true) {
            ContactListScreen(
                state = ContactListUiState(contacts = emptyList(), searchQuery = "", isLoading = false),
                actions = ContactsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-list-search-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92ListSearchEmpty() {
        DynamicTheme(darkTheme = true) {
            ContactListScreen(
                state = ContactListUiState(contacts = emptyList(), searchQuery = "Zoe", isLoading = false),
                actions = ContactsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-list-selection-mode", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93ListSelectionMode() {
        DynamicTheme(darkTheme = true) {
            val selectedContacts = listOf(
                sampleContact(1, "Aisha", "Rahman", phone = "+1 415 555 0102"),
                sampleContact(2, "Ben", "Carter", phone = "+1 628 555 0119"),
            )
            LazyListScaffold(
                topBar = {
                    TopAppBar(
                        title = { Text(pluralStringResource(R.plurals.selected_count, 2, 2)) },
                        navigationIcon = { IconButton(onClick = {}) { IconClose() } },
                        actions = {
                            IconButton(onClick = {}) { IconGroup() }
                            IconButton(onClick = {}) { IconMove() }
                            IconButton(onClick = {}) { IconShare() }
                            IconButton(onClick = {}) { IconDelete() }
                        },
                    )
                },
                horizontalPadding = 16.dp,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(selectedContacts.size) { idx ->
                    ContactItem(
                        contact = selectedContacts[idx],
                        isSelected = true,
                        showAccountLabels = false,
                        decodePhoto = { null },
                        onClick = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-groups-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94GroupsEmpty() {
        DynamicTheme(darkTheme = true) {
            GroupsScreen(
                state = GroupsUiState(groups = emptyList(), isLoading = false),
                actions = ContactsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-groups-states", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95GroupsStates() {
        DynamicTheme(darkTheme = true) {
            val expandedDesc = stringResource(R.string.group_expanded)
            val collapsedDesc = stringResource(R.string.group_collapsed)
            LazyListScaffold(
                horizontalPadding = 8.dp,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = expandedDesc },
                    ) {
                        ListItem(
                            content = { Text("Friends", fontWeight = FontWeight.Medium) },
                            supportingContent = { Text(pluralStringResource(R.plurals.contacts_count, 2, 2)) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
                    }
                }
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = collapsedDesc },
                    ) {
                        ListItem(
                            content = { Text("Family", fontWeight = FontWeight.Medium) },
                            supportingContent = { Text(pluralStringResource(R.plurals.contacts_count, 3, 3)) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-contact-detail-full", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96ContactDetailFull() {
        DynamicTheme(darkTheme = true) {
            val contact = sampleContact(
                id = 10,
                firstName = "",
                lastName = "Smith",
                isFavorite = true,
                phone = "+1 415 555 0102",
                dates = listOf(Event(101, LocalDate(2015, 6, 10), CDKEvent.TYPE_ANNIVERSARY)),
                genders = listOf(Gender(102, Gender.FEMALE, "")),
            )
            ContactDetailsScreen(
                state = ContactDetailsUiState(
                    contact = contact,
                    groups = emptyList(),
                    platforms = ContactPlatforms(whatsAppVideoId = 1L),
                    isGoogleMeetInstalled = true,
                ),
                actions = ContactsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-contact-not-found", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97ContactNotFound() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = "", onNavigateBack = {}) { padding ->
                EmptyState(
                    title = stringResource(R.string.contact_not_found),
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "98-permissions-gate", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98PermissionsGate() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.app_name)) { padding ->
                val prompt = stringResource(R.string.grant_contacts_permission)
                PermissionWall(
                    title = prompt,
                    actionLabel = prompt,
                    onRequest = {},
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99-settings-main", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99SettingsMain() {
        DynamicTheme(darkTheme = true) {
            LazyListScaffold(horizontalPadding = 16.dp) {
                item {
                    Column(Modifier.fillMaxWidth()) {
                        Text(
                            text = stringResource(R.string.calendar_sync),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
                        )
                        ListItem(
                            content = { Text(stringResource(R.string.sync_contacts_calendar)) },
                            supportingContent = {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(top = 4.dp),
                                ) {
                                    Button(onClick = {}) {
                                        Text(stringResource(R.string.grant_calendar_permissions))
                                    }
                                }
                            },
                        )
                        HorizontalDivider()
                    }
                }
                item {
                    Column(Modifier.fillMaxWidth()) {
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = stringResource(R.string.display),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
                        )
                        SettingsSwitchRow(
                            title = stringResource(R.string.show_account_labels),
                            checked = true,
                            onCheckedChange = {},
                        )
                        HorizontalDivider()
                        Text(
                            text = stringResource(R.string.sort_by),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
                        )
                        SettingsRadioRow(
                            label = stringResource(R.string.first_name),
                            selected = true,
                            onSelect = {},
                        )
                        SettingsRadioRow(
                            label = stringResource(R.string.last_name),
                            selected = false,
                            onSelect = {},
                        )
                        HorizontalDivider()
                    }
                }
                item {
                    Column(Modifier.fillMaxWidth()) {
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = stringResource(R.string.backup_and_export),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
                        )
                        SettingsRow(
                            title = stringResource(R.string.export_contacts),
                            onClick = {},
                            trailingContent = { IconDownload() },
                        )
                        HorizontalDivider()
                        SettingsRow(
                            title = stringResource(R.string.import_vcf_file),
                            onClick = {},
                            trailingContent = { IconArrowDropDown() },
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "100-settings-accounts", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview100SettingsAccounts() {
        DynamicTheme(darkTheme = true) {
            LazyListScaffold(horizontalPadding = 16.dp) {
                item {
                    Column(Modifier.fillMaxWidth()) {
                        Text(
                            text = stringResource(R.string.backup_and_export),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
                        )
                        SettingsRow(
                            title = stringResource(R.string.export_contacts),
                            onClick = {},
                            trailingContent = { IconDownload() },
                        )
                        HorizontalDivider()
                        SettingsRow(
                            title = stringResource(R.string.import_vcf_file),
                            onClick = {},
                            trailingContent = { IconArrowDropDown() },
                        )
                        HorizontalDivider()
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = stringResource(R.string.visible_accounts),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
                        )
                        SettingsRow(
                            title = stringResource(R.string.on_device),
                            trailingContent = { Checkbox(checked = true, onCheckedChange = {}) },
                        )
                        HorizontalDivider()
                        SettingsRow(
                            title = stringResource(R.string.sim_slot_label, 1),
                            trailingContent = { Checkbox(checked = true, onCheckedChange = {}) },
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "101-edit-contact-new", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview101EditContactNew() {
        DynamicTheme(darkTheme = true) {
            val draft = ContactViewModel.ContactDraft(
                firstName = "Aisha",
                middleName = "M.",
                lastName = "Rahman",
                nickname = "Ash",
                company = "Acme Design",
            )
            DetailScaffold(
                title = stringResource(R.string.add_contact),
                onClose = {},
                actions = { Button(onClick = {}) { Text(stringResource(R.string.save)) } },
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    EditContactAccountSection(
                        draft = draft,
                        accounts = SAMPLE_ACCOUNTS,
                        restriction = CLOUD_RESTRICTION,
                        onAccountChange = { _, _ -> },
                    )
                    Spacer(Modifier.height(12.dp))
                    Box(
                        modifier = Modifier
                            .size(96.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.secondaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        IconAddPhoto(
                            modifier = Modifier.size(40.dp),
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    TextButton(onClick = {}) {
                        Text(stringResource(R.string.add_picture))
                    }
                    Spacer(Modifier.height(8.dp))
                    EditContactNameSection(
                        draft = draft,
                        contactId = null,
                        isSimAccount = false,
                        onUpdate = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "102-edit-contact-details", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview102EditContactDetails() {
        DynamicTheme(darkTheme = true) {
            val bmp = remember { syntheticAvatarBitmap().asImageBitmap() }
            val draft = ContactViewModel.ContactDraft(
                phoneNumbers = listOf(PhoneNumber(1, "+1 415 555 0102", CDKPhone.TYPE_CUSTOM, label = "Studio")),
                emails = listOf(Email(2, "aisha@example.com", CDKEmail.TYPE_HOME)),
                addresses = listOf(Address(3, "1200 Market St", CDKStructuredPostal.TYPE_HOME)),
            )
            DetailScaffold(
                title = stringResource(R.string.edit_contact),
                onClose = {},
                actions = { Button(onClick = {}) { Text(stringResource(R.string.save)) } },
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Image(
                            bitmap = bmp,
                            contentDescription = stringResource(R.string.contact_photo),
                            modifier = Modifier.size(72.dp).clip(CircleShape),
                            contentScale = ContentScale.Crop,
                        )
                        Image(
                            bitmap = bmp,
                            contentDescription = stringResource(R.string.contact_photo_description, "Aisha Rahman"),
                            modifier = Modifier.size(48.dp).clip(CircleShape),
                            contentScale = ContentScale.Crop,
                        )
                    }
                    Row {
                        TextButton(onClick = {}) { Text(stringResource(R.string.change_picture)) }
                        TextButton(onClick = {}) { Text(stringResource(R.string.remove)) }
                    }
                    Spacer(Modifier.height(8.dp))
                    EditContactDetailGroups(
                        draft = draft,
                        mobileIndex = 0,
                        homeEmailIndex = 0,
                        onUpdate = {},
                        isSimAccount = false,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "103-edit-contact-dates-gender", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview103EditContactDatesGender() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                val backStack = rememberNavBackStack<Route>(Route.ContactsList)
                val draft = ContactViewModel.ContactDraft(
                    phoneNumbers = listOf(PhoneNumber(1, "+1 415 555 0102", CDKPhone.TYPE_MOBILE)),
                    birthday = LocalDate(1992, 3, 15),
                    dates = listOf(Event(2, LocalDate(2018, 6, 20), CDKEvent.TYPE_CUSTOM, label = "Work")),
                    genderCode = Gender.OTHER,
                    genderText = "",
                )
                DetailScaffold(
                    title = stringResource(R.string.edit_contact),
                    onClose = {},
                    actions = {},
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        EditContactCommPrefSection(draft = draft, contactId = null, onUpdate = {})
                        Spacer(Modifier.height(12.dp))
                        EditContactBirthday(backStack = backStack, birthday = draft.birthday, setBirthday = {})
                        Spacer(Modifier.height(12.dp))
                        EditContactDateDetails(
                            backStack = backStack,
                            details = draft.dates,
                            onDetailsChange = {},
                            icon = { DateDetailsAddIcon() },
                            options = listOf(CDKEvent.TYPE_ANNIVERSARY, CDKEvent.TYPE_OTHER, CDKEvent.TYPE_CUSTOM),
                        )
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = "",
                            onValueChange = {},
                            placeholder = { Text(stringResource(R.string.enter_custom_label)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(12.dp))
                        EditContactGenderSection(draft = draft, contactId = null, onUpdate = {})
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "104-edit-contact-sim", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview104EditContactSim() {
        DynamicTheme(darkTheme = true) {
            val draft = ContactViewModel.ContactDraft(
                accountName = "1",
                accountType = SIM_ACCOUNT_TYPE,
            )
            DetailScaffold(
                title = stringResource(R.string.add_contact),
                onClose = {},
                actions = { Button(onClick = {}) { Text(stringResource(R.string.save)) } },
            ) {
                Column(Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.sim_name_or_phone_required),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.sim_limited_fields_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    EditContactNameSection(draft = draft, contactId = null, isSimAccount = true, onUpdate = {})
                    Spacer(Modifier.height(12.dp))
                    EditContactDetailGroups(
                        draft = draft,
                        mobileIndex = 0,
                        homeEmailIndex = 0,
                        onUpdate = {},
                        isSimAccount = true,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "105-account-platform-choices", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview105AccountAndPlatformChoices() {
        DynamicTheme(darkTheme = true) {
            DetailScaffold(
                title = stringResource(R.string.select_account),
                onClose = {},
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(vertical = 4.dp)) {
                            ListItem(
                                content = { Text(stringResource(R.string.on_device)) },
                                supportingContent = {
                                    Text(stringResource(R.string.account_unavailable_cloud_default, "alex@example.com"))
                                },
                            )
                            ListItem(
                                content = {
                                    Text(stringResource(R.string.account_display_format, "Personal", "com.google"))
                                },
                            )
                        }
                    }
                    Text(
                        text = stringResource(R.string.preferred_contact_method),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(vertical = 4.dp)) {
                            ListItem(content = { Text(stringResource(R.string.none)) })
                            ListItem(content = { Text(stringResource(R.string.system_default)) })
                            ListItem(content = { Text(stringResource(R.string.signal)) })
                            ListItem(content = { Text(stringResource(R.string.whatsapp)) })
                            ListItem(content = { Text(stringResource(R.string.telegram)) })
                            ListItem(content = { Text(stringResource(R.string.google_meet)) })
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "106-add-account-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview106AddAccountDialog() {
        DynamicTheme(darkTheme = true) {
            TextInputDialog(
                title = stringResource(R.string.add_contacts_account),
                label = stringResource(R.string.account_name),
                confirmLabel = stringResource(R.string.add),
                dismissLabel = stringResource(R.string.cancel),
                modifier = Modifier.widthIn(max = 560.dp),
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "107-rename-account-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview107RenameAccountDialog() {
        DynamicTheme(darkTheme = true) {
            AlertDialog(
                onDismissRequest = {},
                modifier = Modifier.widthIn(max = 560.dp),
                title = { Text(stringResource(R.string.rename_account)) },
                text = {
                    OutlinedTextField(
                        value = "Work",
                        onValueChange = {},
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(stringResource(R.string.account_name)) },
                    )
                },
                confirmButton = { TextButton(onClick = {}) { Text(stringResource(R.string.save)) } },
                dismissButton = { TextButton(onClick = {}) { Text(stringResource(R.string.cancel)) } },
            )
        }
    }

    @PreviewTest
    @Preview(name = "108-delete-account-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview108DeleteAccountDialog() {
        DynamicTheme(darkTheme = true) {
            ConfirmDialog(
                title = stringResource(R.string.delete_account),
                message = stringResource(R.string.delete_local_account_confirm),
                confirmLabel = stringResource(R.string.delete),
                dismissLabel = stringResource(R.string.cancel),
                destructive = true,
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "109-rename-group-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview109RenameGroupDialog() {
        DynamicTheme(darkTheme = true) {
            RenameGroupDialog(currentName = "Friends", onDismiss = {}, onConfirm = {})
        }
    }

    @PreviewTest
    @Preview(name = "110-add-group-placeholder", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview110AddGroupPlaceholder() {
        DynamicTheme(darkTheme = true) {
            TextInputDialog(
                title = stringResource(R.string.add_group),
                placeholder = stringResource(R.string.enter_group_name),
                confirmLabel = stringResource(R.string.add),
                dismissLabel = stringResource(R.string.cancel),
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "111-add-to-group-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview111AddToGroupEmpty() {
        DynamicTheme(darkTheme = true) {
            AlertDialog(
                onDismissRequest = {},
                modifier = Modifier.widthIn(max = 560.dp),
                title = { Text(stringResource(R.string.add_to_group)) },
                text = { Text(stringResource(R.string.no_groups_found)) },
                confirmButton = { TextButton(onClick = {}) { Text(stringResource(R.string.ok)) } },
            )
        }
    }

    @PreviewTest
    @Preview(name = "112-delete-contact-named", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview112DeleteContactNamed() {
        DynamicTheme(darkTheme = true) {
            AlertDialog(
                onDismissRequest = {},
                modifier = Modifier.widthIn(max = 560.dp),
                title = { Text(stringResource(R.string.delete_contact_title)) },
                text = { Text(stringResource(R.string.delete_contact_name_confirm, "Aisha Rahman")) },
                confirmButton = {
                    TextButton(onClick = {}) {
                        Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = { TextButton(onClick = {}) { Text(stringResource(R.string.cancel)) } },
            )
        }
    }

    @PreviewTest
    @Preview(name = "113-delete-contact-unnamed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview113DeleteContactUnnamed() {
        DynamicTheme(darkTheme = true) {
            AlertDialog(
                onDismissRequest = {},
                modifier = Modifier.widthIn(max = 560.dp),
                title = { Text(stringResource(R.string.delete_contact_title)) },
                text = { Text(stringResource(R.string.delete_contact_confirm)) },
                confirmButton = {
                    TextButton(onClick = {}) {
                        Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = { TextButton(onClick = {}) { Text(stringResource(R.string.cancel)) } },
            )
        }
    }

    @PreviewTest
    @Preview(name = "114-event-date-picker", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview114EventDatePicker() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                EventDatePickerDialog(
                    id = "birthday",
                    initialDate = LocalDate(1992, 3, 15),
                    onDismiss = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "115-move-to-account", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview115MoveToAccount() {
        DynamicTheme(darkTheme = true) {
            val simLabel = stringResource(R.string.sim_slot_label, 1)
            MoveToAccountDialog(
                contactCount = 3,
                accounts = SAMPLE_ACCOUNTS,
                sourceAccounts = setOf(ContactAccount("Personal", "com.google")),
                simLabels = mapOf("${SIM_ACCOUNT_TYPE}|1" to simLabel),
                selectedAccount = null,
                restriction = CLOUD_RESTRICTION,
                onSelectAccount = {},
                onClearSelection = {},
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "116-move-to-sim-warning", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview116MoveToSimWarning() {
        DynamicTheme(darkTheme = true) {
            val simLabel = stringResource(R.string.sim_slot_label, 1)
            MoveToAccountDialog(
                contactCount = 1,
                accounts = SAMPLE_ACCOUNTS,
                sourceAccounts = emptySet(),
                simLabels = mapOf("${SIM_ACCOUNT_TYPE}|1" to simLabel),
                selectedAccount = ContactAccount("1", SIM_ACCOUNT_TYPE),
                simLossLabels = listOf(
                    stringResource(R.string.move_dropped_photo),
                    stringResource(R.string.move_dropped_addresses),
                ),
                onSelectAccount = {},
                onClearSelection = {},
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "117-move-sim-dropped-fields", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview117MoveSimDroppedFields() {
        DynamicTheme(darkTheme = true) {
            AlertDialog(
                onDismissRequest = {},
                modifier = Modifier.widthIn(max = 560.dp),
                title = { Text(stringResource(R.string.move_to_sim_warning_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(R.string.move_dropped_photo))
                        Text(stringResource(R.string.move_dropped_extra_phones))
                        Text(stringResource(R.string.move_dropped_extra_emails))
                        Text(stringResource(R.string.move_dropped_addresses))
                        Text(stringResource(R.string.move_dropped_dates))
                        Text(stringResource(R.string.move_dropped_organization))
                        Text(stringResource(R.string.move_dropped_note))
                        Text(stringResource(R.string.move_dropped_nickname))
                        Text(stringResource(R.string.move_dropped_gender))
                        Text(stringResource(R.string.move_dropped_comm_pref))
                        Text(stringResource(R.string.move_dropped_groups))
                        Text(stringResource(R.string.move_dropped_ringtone))
                        Text(stringResource(R.string.move_dropped_favorite))
                    }
                },
                confirmButton = {
                    TextButton(onClick = {}) {
                        Text(stringResource(R.string.move_anyway), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = { TextButton(onClick = {}) { Text(stringResource(R.string.back)) } },
            )
        }
    }

    @PreviewTest
    @Preview(name = "118-import-vcf", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview118ImportVcf() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.import_contacts),
                onNavigateBack = {},
            ) { padding ->
                Column(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        pluralStringResource(R.plurals.import_summary_contacts, 3, 3),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = true, onClick = null)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.import_to_existing_account))
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = false, onClick = null)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.create_new_account_option))
                            }
                        }
                    }
                    AccountSelectorDropdown(
                        accounts = SAMPLE_ACCOUNTS,
                        selectedAccount = null,
                        restriction = CLOUD_RESTRICTION,
                        onSelect = {},
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            OutlinedTextField(
                                value = "",
                                onValueChange = {},
                                label = { Text(stringResource(R.string.account_name)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    ContactCard(contact = sampleContact(1, "Aisha", "Rahman", phone = "+1 415 555 0102"))
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "119-insert-or-edit", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview119InsertOrEdit() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.add_number_to_contact),
                onClose = {},
                search = ScaffoldSearch(
                    query = "",
                    onQueryChange = {},
                    placeholder = stringResource(R.string.search),
                ),
                bottomBar = {
                    Row(
                        Modifier.fillMaxWidth().padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = {}) { Text(stringResource(R.string.cancel)) }
                        Button(onClick = {}) { Text(stringResource(R.string.create_new_contact)) }
                    }
                },
            ) { padding ->
                Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.add_number_to_contact),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "+1 415 555 0199",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "120-crop-photo", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview120CropPhoto() {
        DynamicTheme(darkTheme = true) {
            CropPhotoScreen(uri = "", onCropComplete = {}, onCancel = {})
        }
    }

    @PreviewTest
    @Preview(name = "121-move-save-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview121MoveAndSaveSnackbars() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.edit_contact),
                onNavigateBack = {},
            ) { padding ->
                Column(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(PaddingValues(16.dp)),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Snackbar { Text(stringResource(R.string.save_failed)) }
                    Snackbar { Text(stringResource(R.string.cloud_default_rejected, "alex@example.com")) }
                    Snackbar { Text(stringResource(R.string.cloud_default_rejected_generic)) }
                    Snackbar { Text(pluralStringResource(R.plurals.move_success, 3, 3)) }
                    Snackbar { Text(pluralStringResource(R.plurals.move_partial_failure, 2, 2, 1)) }
                    Snackbar { Text(stringResource(R.string.move_failed)) }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "122-action-error-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview122ActionErrorSnackbars() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.contacts),
                onNavigateBack = {},
            ) { padding ->
                Column(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(PaddingValues(16.dp)),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Snackbar { Text(stringResource(R.string.account_name_exists)) }
                    Snackbar { Text(stringResource(R.string.rename_group_failed)) }
                    Snackbar { Text(stringResource(R.string.export_failed)) }
                    Snackbar { Text(stringResource(R.string.share_failed)) }
                    Snackbar { Text(stringResource(R.string.photo_load_failed)) }
                    Snackbar { Text(stringResource(R.string.number_copied)) }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "123-sim-contact-detail", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview123SimContactDetail() {
        DynamicTheme(darkTheme = true) {
            val contact = sampleContact(
                id = -1_000_000_011L,
                firstName = "Sim",
                lastName = "Person",
                accountType = SIM_ACCOUNT_TYPE,
                accountName = "1",
                phone = "+1 415 555 0111",
                simIndex = 11L,
            )
            ContactDetailsScreen(
                state = ContactDetailsUiState(
                    contact = contact,
                    groups = emptyList(),
                    platforms = ContactPlatforms(),
                    isGoogleMeetInstalled = false,
                ),
                actions = ContactsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "124-sim-my-numbers", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview124SimMyNumbers() {
        DynamicTheme(darkTheme = true) {
            ContactListScreen(
                state = ContactListUiState(
                    contacts = listOf(
                        sampleContact(1, "Aisha", "Rahman", phone = "+1 415 555 0102"),
                    ),
                    simProfiles = listOf(
                        com.vayunmathur.contacts.domain.SimProfile(
                            subscriptionId = 1,
                            slotIndex = 0,
                            displayName = "SIM 1",
                            carrierName = "T-Mobile",
                            phoneNumber = "+14155550100",
                            isEmbedded = false,
                        ),
                        com.vayunmathur.contacts.domain.SimProfile(
                            subscriptionId = 2,
                            slotIndex = 1,
                            displayName = null,
                            carrierName = null,
                            phoneNumber = "+442079460958",
                            isEmbedded = true,
                        ),
                    ),
                ),
                actions = ContactsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "125-sim-error-messages", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview125SimErrorMessages() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.edit_contact),
                onNavigateBack = {},
            ) { padding ->
                Column(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(PaddingValues(16.dp)),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Snackbar { Text(stringResource(R.string.sim_phone_required)) }
                    Snackbar { Text(stringResource(R.string.sim_invalid_phone)) }
                    Snackbar { Text(stringResource(R.string.sim_name_too_long)) }
                    Snackbar { Text(stringResource(R.string.sim_phone_too_long)) }
                    Snackbar { Text(stringResource(R.string.sim_storage_full)) }
                    Snackbar { Text(stringResource(R.string.sim_not_writable)) }
                    Snackbar { Text(stringResource(R.string.sim_email_not_supported)) }
                    Snackbar { Text(stringResource(R.string.delete_failed)) }
                }
            }
        }
    }
}
