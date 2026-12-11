package com.vayunmathur.travel.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ElevatedCard
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.travel.R
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.network.StayGuestInputDto
import com.vayunmathur.travel.network.StayLoyaltyAccountDto
import com.vayunmathur.travel.platform.StayBookingState
import com.vayunmathur.travel.platform.StayGuestsActions

/**
 * Stateless stay guest-details form: total, guest/contact fields (date of
 * birth via the shared date-picker dialog route) and the pay action.
 * Rendered from literals by previews.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StayGuestsScreen(
    booking: StayBookingState,
    amount: String,
    currency: String,
    paying: Boolean,
    backStack: NavBackStack<Route>,
    actions: StayGuestsActions,
) {
    var givenName by rememberSaveable { mutableStateOf("") }
    var familyName by rememberSaveable { mutableStateOf("") }
    var bornOn by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var phone by rememberSaveable { mutableStateOf("") }
    var loyaltyProgramme by rememberSaveable { mutableStateOf("") }
    var loyaltyNumber by rememberSaveable { mutableStateOf("") }

    val wide = isExpandedWidth()
    val loading = booking is StayBookingState.Loading
    AppScaffold(
        title = stringResource(R.string.guest_details),
        onNavigateBack = { actions.back() },
        isRefreshing = loading,
    ) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.total),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            formatMoney(amount, currency),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                AdaptiveFieldPair(
                    wide = wide,
                    first = { mod ->
                        OutlinedTextField(
                            givenName,
                            { givenName = it },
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
                            familyName,
                            { familyName = it },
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
                    bornOn,
                    onDate = { bornOn = it },
                    backStack = backStack,
                    resultKey = "travel-stay-guest-dob",
                    dateFormat = DateString::monthDayYear,
                    maxDate = today,
                )
                AdaptiveFieldPair(
                    wide = wide,
                    first = { mod ->
                        OutlinedTextField(
                            email,
                            { email = it },
                            label = { Text(stringResource(UiR.string.email)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Email,
                                imeAction = ImeAction.Next,
                            ),
                            modifier = mod,
                        )
                    },
                    second = { mod ->
                        OutlinedTextField(
                            phone,
                            { phone = it },
                            label = { Text(stringResource(R.string.phone_e_g_14155550123)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Phone,
                                imeAction = ImeAction.Next,
                            ),
                            modifier = mod,
                        )
                    },
                )
                Text(
                    stringResource(R.string.hotel_loyalty_optional),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        loyaltyProgramme,
                        { loyaltyProgramme = it },
                        label = { Text(stringResource(R.string.programme)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        loyaltyNumber,
                        { loyaltyNumber = it },
                        label = { Text(stringResource(R.string.number)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Ascii,
                            imeAction = ImeAction.Done,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                }
                (booking as? StayBookingState.Error)?.let {
                    Text(
                        it.message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                Button(
                    onClick = {
                        val loyalty = if (loyaltyNumber.isNotBlank()) {
                            StayLoyaltyAccountDto(
                                programmeName = loyaltyProgramme.trim(),
                                accountNumber = loyaltyNumber.trim(),
                            )
                        } else {
                            null
                        }
                        actions.bookStay(
                            StayGuestInputDto(
                                givenName.trim(),
                                familyName.trim(),
                                bornOn,
                                loyaltyProgrammeAccount = loyalty,
                            ),
                            email.trim(),
                            phone.trim(),
                        )
                    },
                    enabled = !loading && !paying &&
                        givenName.isNotBlank() &&
                        familyName.isNotBlank() &&
                        bornOn.isNotBlank() &&
                        email.contains("@") &&
                        phone.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (loading) {
                        Text(stringResource(R.string.booking))
                    } else {
                        Text(stringResource(R.string.continue_to_payment))
                    }
                }
            }
        }
    }
}
