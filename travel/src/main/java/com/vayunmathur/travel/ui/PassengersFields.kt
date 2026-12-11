package com.vayunmathur.travel.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.ExposedDropdownMenu
import com.vayunmathur.library.ui.ExposedDropdownMenuAnchorType
import com.vayunmathur.library.ui.ExposedDropdownMenuBox
import com.vayunmathur.library.ui.ExposedDropdownMenuDefaults
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.travel.R
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.network.AirlineDto
import com.vayunmathur.travel.network.IdentityDocumentDto
import com.vayunmathur.travel.network.LoyaltyAccountDto
import com.vayunmathur.travel.network.OfferPassengerDto
import com.vayunmathur.travel.network.PassengerInputDto

/** Row of saved booking profiles; tapping one prefills the lead passenger. */
@Composable
internal fun ProfilePrefillRow(
    profiles: List<com.vayunmathur.travel.data.Customer>,
    onPick: (com.vayunmathur.travel.data.Customer) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.prefill_from_profile),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            profiles.forEach { profile ->
                FilterChip(
                    selected = false,
                    onClick = { onPick(profile) },
                    label = { Text(profile.displayName) },
                )
            }
        }
    }
}

@Composable
internal fun IdentityDocumentFields(
    doc: IdentityDocumentDto?,
    backStack: NavBackStack<Route>,
    resultKey: String,
    onChange: (IdentityDocumentDto) -> Unit,
) {
    val current = doc ?: IdentityDocumentDto()
    val wide = isExpandedWidth()
    Text(
        stringResource(R.string.passport),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    AdaptiveFieldPair(
        wide = wide,
        first = { mod ->
            OutlinedTextField(
                value = current.uniqueIdentifier,
                onValueChange = { onChange(current.copy(uniqueIdentifier = it)) },
                label = { Text(stringResource(R.string.passport_number)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next),
                modifier = mod,
            )
        },
        second = { mod ->
            OutlinedTextField(
                value = current.issuingCountryCode,
                onValueChange = { onChange(current.copy(issuingCountryCode = it.uppercase().take(2))) },
                label = { Text(stringResource(R.string.issuing_country_e_g_gb)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next),
                modifier = mod,
            )
        },
    )
    DateField(
        stringResource(R.string.expiry_date),
        current.expiresOn,
        onDate = { onChange(current.copy(expiresOn = it)) },
        backStack = backStack,
        resultKey = resultKey,
        dateFormat = DateString::monthDayYear,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LoyaltyFields(
    account: LoyaltyAccountDto?,
    airlines: List<AirlineDto>,
    onChange: (LoyaltyAccountDto?) -> Unit,
) {
    val current = account ?: LoyaltyAccountDto()
    Text(
        stringResource(R.string.frequent_flyer_optional),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AirlineDropdown(
            airlines = airlines,
            selectedIata = current.airlineIataCode,
            modifier = Modifier.weight(1f),
        ) { iata ->
            val next = current.copy(airlineIataCode = iata)
            onChange(if (next.airlineIataCode.isBlank() && next.accountNumber.isBlank()) null else next)
        }
        OutlinedTextField(
            value = current.accountNumber,
            onValueChange = {
                val next = current.copy(accountNumber = it)
                onChange(if (next.airlineIataCode.isBlank() && next.accountNumber.isBlank()) null else next)
            },
            label = { Text(stringResource(R.string.number)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Searchable airline picker: the user types to filter by name or IATA code and
 * taps a result. Falls back to a plain 2-letter code field until the reference
 * list has loaded (or if it failed to load).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AirlineDropdown(
    airlines: List<AirlineDto>,
    selectedIata: String,
    modifier: Modifier = Modifier,
    onSelect: (String) -> Unit,
) {
    if (airlines.isEmpty()) {
        OutlinedTextField(
            value = selectedIata,
            onValueChange = { onSelect(it.uppercase().take(2)) },
            label = { Text(stringResource(R.string.airline)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
            modifier = modifier,
        )
        return
    }
    val selectedName = airlines.firstOrNull { it.iataCode == selectedIata }?.name ?: selectedIata
    var expanded by remember { mutableStateOf(false) }
    var query by rememberSaveable(selectedName) { mutableStateOf(selectedName) }
    val filtered = remember(query, airlines) {
        if (query.isBlank()) {
            airlines
        } else {
            airlines.filter {
                it.name.contains(query, ignoreCase = true) || it.iataCode.contains(query, ignoreCase = true)
            }
        }
    }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = {
                query = it
                expanded = true
                if (it.isBlank()) onSelect("")
            },
            label = { Text(stringResource(R.string.airline)) },
            singleLine = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable)
                .fillMaxWidth(),
        )
        if (filtered.isNotEmpty()) {
            ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                filtered.forEach { airline ->
                    DropdownMenuItem(
                        text = { Text("${airline.name} (${airline.iataCode})") },
                        onClick = {
                            onSelect(airline.iataCode)
                            query = airline.name
                            expanded = false
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun InfantLinkField(
    selected: String?,
    infantOptions: List<Pair<String, String>>,
    onSelect: (String?) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.accompanying_infant),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(selected = selected.isNullOrBlank(), onClick = { onSelect(null) }, label = { Text(stringResource(UiR.string.none)) })
            infantOptions.forEach { (id, label) ->
                FilterChip(selected = selected == id, onClick = { onSelect(id) }, label = { Text(label) })
            }
        }
    }
}

@Composable
internal fun AdaptiveFieldPair(
    wide: Boolean,
    first: @Composable (Modifier) -> Unit,
    second: @Composable (Modifier) -> Unit,
) {
    if (wide) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            first(Modifier.weight(1f))
            second(Modifier.weight(1f))
        }
    } else {
        first(Modifier.fillMaxWidth())
        second(Modifier.fillMaxWidth())
    }
}

@Composable
internal fun ChipRow(
    label: String,
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { (value, text) ->
                FilterChip(
                    selected = selected == value,
                    onClick = { onSelect(value) },
                    label = { Text(text) },
                )
            }
        }
    }
}

internal fun passengerLabel(index: Int, total: Int, ref: OfferPassengerDto?): String {
    val kind = when (ref?.type) {
        "child" -> ref.age?.let { "Child ($it)" } ?: "Child"
        "infant_without_seat" -> "Infant"
        else -> "Adult"
    }
    return if (total > 1) "$kind ${index + 1}" else "$kind"
}

internal fun PassengerInputDto.isValid(ref: OfferPassengerDto?, identityRequired: Boolean): Boolean {
    val isAdult = (ref?.type ?: "adult") == "adult"
    val base = title.isNotBlank() &&
        givenName.isNotBlank() &&
        familyName.isNotBlank() &&
        bornOn.isNotBlank() &&
        gender.isNotBlank()
    val contact = !isAdult || (email.contains("@") && phoneNumber.isNotBlank())
    val identity = !identityRequired || (
        identityDocument != null &&
            identityDocument.uniqueIdentifier.isNotBlank() &&
            identityDocument.issuingCountryCode.isNotBlank() &&
            identityDocument.expiresOn.isNotBlank()
        )
    return base && contact && identity
}
