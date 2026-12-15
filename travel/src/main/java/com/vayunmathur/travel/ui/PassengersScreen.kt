package com.vayunmathur.travel.ui
import com.vayunmathur.travel.R

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ElevatedCard
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconContacts
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.data.Customer
import com.vayunmathur.travel.network.AirlineDto
import com.vayunmathur.travel.network.OfferPassengerDto
import com.vayunmathur.travel.network.PassengerInputDto
import com.vayunmathur.travel.platform.BookingState
import com.vayunmathur.travel.platform.PassengersActions
import com.vayunmathur.travel.platform.buildSessionContactPickerIntent
import com.vayunmathur.travel.platform.readSessionContact
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.rememberMessenger

private val TITLES = listOf("mr", "ms", "mrs", "miss")

/**
 * Stateless passengers step: one form per traveller, with profile prefill
 * and identity/loyalty sections. Rendered from literals by previews; the
 * date fields push the shared date-picker dialog route via [backStack].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PassengersScreen(
    passengers: List<PassengerInputDto>,
    offerPassengers: List<OfferPassengerDto>,
    identityRequired: Boolean,
    missingMessage: String?,
    missingFields: List<String>,
    profiles: List<Customer>,
    airlines: List<AirlineDto>,
    booking: BookingState,
    backStack: NavBackStack<Route>,
    actions: PassengersActions,
    canImportContacts: Boolean = android.os.Build.VERSION.SDK_INT >= 37,
    scrollState: ScrollState = rememberScrollState(),
) {
    // Infants that must be linked to an accompanying adult.
    val infantOptions = passengers.mapIndexedNotNull { index, p ->
        val type = offerPassengers.getOrNull(index)?.type
        if (type == "infant_without_seat") p.id to "Infant ${index + 1}" else null
    }
    val linkedInfantIds = passengers.mapNotNull { it.infantPassengerId }.filter { it.isNotBlank() }.toSet()

    AppScaffold(
        title = stringResource(R.string.passengers),
        onNavigateBack = { actions.back() },
    ) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (missingMessage != null) {
                Text(
                    missingMessage,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (profiles.isNotEmpty()) {
                ProfilePrefillRow(profiles) { actions.prefillProfile(it) }
            }
            passengers.forEachIndexed { index, passenger ->
                PassengerForm(
                    index = index,
                    total = passengers.size,
                    passenger = passenger,
                    passengerRef = offerPassengers.getOrNull(index),
                    identityRequired = identityRequired,
                    identityMissing = missingFields,
                    infantOptions = infantOptions,
                    airlines = airlines,
                    backStack = backStack,
                    canImportContacts = canImportContacts,
                    onChange = { actions.updatePassenger(index, it) },
                )
            }

            val allInfantsLinked = infantOptions.all { it.first in linkedInfantIds }
            val creating = booking is BookingState.Loading
            (booking as? BookingState.Error)?.let {
                Text(
                    it.message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Button(
                onClick = { actions.createTrip() },
                enabled = passengers.isNotEmpty() &&
                    passengers.indices.all { passengers[it].isValid(offerPassengers.getOrNull(it), identityRequired) } &&
                    allInfantsLinked && !creating,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (creating) stringResource(R.string.creating_trip) else stringResource(R.string.continue_to_extras)) }
        }
        }
    }
}

@Composable
private fun PassengerForm(
    index: Int,
    total: Int,
    passenger: PassengerInputDto,
    passengerRef: OfferPassengerDto?,
    identityRequired: Boolean,
    identityMissing: List<String>,
    infantOptions: List<Pair<String, String>>,
    airlines: List<AirlineDto>,
    backStack: NavBackStack<Route>,
    canImportContacts: Boolean,
    onChange: (PassengerInputDto) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val messenger = rememberMessenger()
    val contactPickerUnavailable = stringResource(R.string.contact_picker_unavailable)
    val wide = isExpandedWidth()
    val type = passengerRef?.type ?: "adult"
    val isAdult = type == "adult"

    val sessionPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = result.data?.data
        if (result.resultCode == android.app.Activity.RESULT_OK && uri != null) {
            scope.launch {
                val info = withContext(Dispatchers.IO) { readSessionContact(context, uri) }
                if (info != null) {
                    onChange(
                        passenger.copy(
                            givenName = info.givenName.ifBlank { passenger.givenName },
                            familyName = info.familyName.ifBlank { passenger.familyName },
                            email = info.email.ifBlank { passenger.email },
                            phoneNumber = info.phone.ifBlank { passenger.phoneNumber },
                            bornOn = info.bornOn.ifBlank { passenger.bornOn },
                        )
                    )
                }
            }
        }
    }

    fun importFromContacts() {
        val intent = buildSessionContactPickerIntent() ?: return
        runCatching { sessionPicker.launch(intent) }
            .onFailure { error ->
                Log.error("Travel.Passengers", "Failed to launch contacts picker", error)
                messenger.show(contactPickerUnavailable)
            }
    }

    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    passengerLabel(index, total, passengerRef),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (canImportContacts) {
                    OutlinedButton(onClick = { importFromContacts() }) {
                        IconContacts(modifier = Modifier.padding(end = 8.dp))
                        Text(stringResource(R.string.contacts))
                    }
                }
            }

            ChipRow(
                stringResource(R.string.passenger_title),
                TITLES.map { it to it.replaceFirstChar(Char::uppercase) },
                passenger.title,
            ) { onChange(passenger.copy(title = it)) }

            AdaptiveFieldPair(
                wide = wide,
                first = { mod ->
                    OutlinedTextField(
                        value = passenger.givenName,
                        onValueChange = { onChange(passenger.copy(givenName = it)) },
                        label = { Text(stringResource(R.string.given_name)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.PersonName,
                            imeAction = ImeAction.Next,
                        ),
                        modifier = mod,
                    )
                },
                second = { mod ->
                    OutlinedTextField(
                        value = passenger.familyName,
                        onValueChange = { onChange(passenger.copy(familyName = it)) },
                        label = { Text(stringResource(R.string.family_name)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.PersonName,
                            imeAction = ImeAction.Next,
                        ),
                        modifier = mod,
                    )
                },
            )

            val today = remember { todayLocal() }
            DateField(
                stringResource(R.string.date_of_birth),
                passenger.bornOn,
                onDate = { onChange(passenger.copy(bornOn = it)) },
                backStack = backStack,
                resultKey = "travel-passenger-dob-$index",
                dateFormat = DateString::monthDayYear,
                maxDate = today,
            )

            val genders = listOf(
                "m" to stringResource(R.string.gender_male),
                "f" to stringResource(R.string.gender_female),
            )
            ChipRow(stringResource(R.string.passenger_gender), genders, passenger.gender) {
                onChange(passenger.copy(gender = it))
            }

            val emailLabel = stringResource(if (isAdult) R.string.email else R.string.email_optional)
            val phoneLabel = stringResource(if (isAdult) R.string.phone_e_g_14155550123 else R.string.phone_optional)
            AdaptiveFieldPair(
                wide = wide,
                first = { mod ->
                    OutlinedTextField(
                        value = passenger.email,
                        onValueChange = { onChange(passenger.copy(email = it)) },
                        label = { Text(emailLabel) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                        modifier = mod,
                    )
                },
                second = { mod ->
                    OutlinedTextField(
                        value = passenger.phoneNumber,
                        onValueChange = { onChange(passenger.copy(phoneNumber = it)) },
                        label = { Text(phoneLabel) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done),
                        modifier = mod,
                    )
                },
            )

            if (identityRequired || identityMissing.isNotEmpty()) {
                HorizontalDivider()
                if (!identityRequired && identityMissing.isNotEmpty()) {
                    Text(
                        stringResource(R.string.passport_may_be_needed),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IdentityDocumentFields(
                    passenger.identityDocument,
                    backStack = backStack,
                    resultKey = "travel-passenger-expiry-$index",
                ) {
                    onChange(passenger.copy(identityDocument = it))
                }
            }

            HorizontalDivider()
            LoyaltyFields(passenger.loyaltyProgrammeAccounts.firstOrNull(), airlines) { acct ->
                onChange(
                    passenger.copy(
                        loyaltyProgrammeAccounts = if (acct == null) emptyList() else listOf(acct),
                    )
                )
            }

            if (isAdult && infantOptions.isNotEmpty()) {
                HorizontalDivider()
                InfantLinkField(
                    selected = passenger.infantPassengerId,
                    infantOptions = infantOptions,
                    onSelect = { onChange(passenger.copy(infantPassengerId = it)) },
                )
            }
        }
    }
}
