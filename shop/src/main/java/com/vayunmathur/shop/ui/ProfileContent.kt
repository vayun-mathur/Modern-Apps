package com.vayunmathur.shop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.shop.R
import com.vayunmathur.shop.data.ShopProfile

/** Draft edits survive tab switches and process recreation, so the draft is saveable state. */
private val ShopProfileSaver = listSaver<ShopProfile, String>(
    save = {
        listOf(
            it.firstName, it.lastName, it.email, it.phone, it.street, it.extendedAddress,
            it.city, it.region, it.country, it.postalCode,
        )
    },
    restore = {
        ShopProfile(
            firstName = it[0], lastName = it[1], email = it[2], phone = it[3], street = it[4],
            extendedAddress = it[5], city = it[6], region = it[7], country = it[8], postalCode = it[9],
        )
    },
)

/**
 * Stateless buyer-profile form: the saved [profile] (or an empty draft) plus
 * [required] for the first-run gate, reporting the validated draft to [onSave].
 */
@Composable
fun ProfileContent(profile: ShopProfile?, required: Boolean, onSave: (ShopProfile) -> Unit) {
    val messenger = rememberMessenger()
    val focusManager = LocalFocusManager.current
    var draft by rememberSaveable(profile, stateSaver = ShopProfileSaver) { mutableStateOf(profile ?: ShopProfile()) }
    val trimmed = draft.trimmed()
    val error = trimmed.validationError()
    val canSave = error == null && trimmed != profile?.trimmed()
    // Captured at composition: the saved confirmation fires from a click callback.
    val profileSavedMessage = stringResource(R.string.profile_saved)
    val submit = {
        focusManager.clearFocus()
        if (canSave) {
            onSave(trimmed)
            if (!required) messenger.show(profileSavedMessage)
        }
    }
    AppScaffold(title = stringResource(R.string.profile_title)) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (required) {
                item {
                    Text(stringResource(R.string.profile_add_details), style = MaterialTheme.typography.titleMedium)
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProfileField(
                        stringResource(R.string.first_name),
                        draft.firstName,
                        capitalization = KeyboardCapitalization.Words,
                        onNext = { focusManager.moveFocus(FocusDirection.Down) },
                    ) { draft = draft.copy(firstName = it) }
                    ProfileField(
                        stringResource(R.string.last_name),
                        draft.lastName,
                        capitalization = KeyboardCapitalization.Words,
                        onNext = { focusManager.moveFocus(FocusDirection.Down) },
                    ) { draft = draft.copy(lastName = it) }
                    ProfileField(
                        stringResource(UiR.string.email),
                        draft.email,
                        keyboard = KeyboardType.Email,
                        onNext = { focusManager.moveFocus(FocusDirection.Down) },
                    ) { draft = draft.copy(email = it) }
                    ProfileField(
                        stringResource(R.string.phone_international),
                        draft.phone,
                        keyboard = KeyboardType.Phone,
                        onNext = { focusManager.moveFocus(FocusDirection.Down) },
                    ) { draft = draft.copy(phone = it) }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.delivery_address), style = MaterialTheme.typography.titleSmall)
                    ProfileField(
                        stringResource(R.string.street_address),
                        draft.street,
                        capitalization = KeyboardCapitalization.Words,
                        onNext = { focusManager.moveFocus(FocusDirection.Down) },
                    ) { draft = draft.copy(street = it) }
                    ProfileField(
                        stringResource(R.string.apartment_address),
                        draft.extendedAddress,
                        onNext = { focusManager.moveFocus(FocusDirection.Down) },
                    ) { draft = draft.copy(extendedAddress = it) }
                    ProfileField(
                        stringResource(R.string.city),
                        draft.city,
                        capitalization = KeyboardCapitalization.Words,
                        onNext = { focusManager.moveFocus(FocusDirection.Down) },
                    ) { draft = draft.copy(city = it) }
                    ProfileField(
                        stringResource(R.string.state_province),
                        draft.region,
                        capitalization = KeyboardCapitalization.Words,
                        onNext = { focusManager.moveFocus(FocusDirection.Down) },
                    ) { draft = draft.copy(region = it) }
                    ProfileField(
                        stringResource(R.string.country_code),
                        draft.country,
                        capitalization = KeyboardCapitalization.Characters,
                        onNext = { focusManager.moveFocus(FocusDirection.Down) },
                    ) { draft = draft.copy(country = it.uppercase().take(2)) }
                    ProfileField(
                        stringResource(R.string.postal_code),
                        draft.postalCode,
                        imeAction = ImeAction.Done,
                        onDone = submit,
                    ) { draft = draft.copy(postalCode = it) }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (error != null && (draft != ShopProfile() || profile != null)) {
                        Text(error, color = MaterialTheme.colorScheme.error)
                    }
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        enabled = canSave,
                        onClick = submit,
                    ) {
                        Text(
                            if (required) stringResource(UiR.string.continue_label) else stringResource(UiR.string.save),
                        )
                    }
                }
            }
        }
    }
}

private fun ShopProfile.trimmed(): ShopProfile = copy(
    firstName = firstName.trim(),
    lastName = lastName.trim(),
    email = email.trim(),
    phone = phone.trim(),
    street = street.trim(),
    extendedAddress = extendedAddress.trim(),
    city = city.trim(),
    region = region.trim(),
    country = country.trim(),
    postalCode = postalCode.trim(),
)

@Composable
private fun ProfileField(
    label: String,
    value: String,
    keyboard: KeyboardType = KeyboardType.Text,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
    imeAction: ImeAction = ImeAction.Next,
    onNext: () -> Unit = {},
    onDone: () -> Unit = {},
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboard,
            capitalization = capitalization,
            imeAction = imeAction,
        ),
        keyboardActions = KeyboardActions(
            onNext = { onNext() },
            onDone = { onDone() },
        ),
    )
}
