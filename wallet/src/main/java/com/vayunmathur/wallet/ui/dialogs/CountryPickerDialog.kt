package com.vayunmathur.wallet.ui.dialogs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.domain.IsoCountries

/**
 * Dialog route (`Route.CountryPickerDialog`, `DialogPage()`) providing a searchable
 * offline ISO-3166 country picker with zero network calls.
 */
@Composable
fun CountryPickerDialog(
    selectedCode: String,
    onSelectCode: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val matches = remember(query) { IsoCountries.search(query) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.country_picker_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // SCAFFOLD SEARCH EXCEPTION: dialog-local ISO-3166 country filter inside AlertDialog
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(R.string.wallet_search_hint)) },
                    leadingIcon = { IconSearch() },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (matches.isEmpty()) {
                    Text(stringResource(R.string.country_picker_no_matches))
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                        items(matches, key = { it.code }) { country ->
                            val isSelected = country.code.equals(selectedCode, ignoreCase = true)
                            ListItem(
                                headlineContent = { Text(country.name) },
                                supportingContent = { Text(country.code) },
                                trailingContent = if (isSelected) ({ IconCheck() }) else null,
                                modifier = Modifier.clickable { onSelectCode(country.code) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (selectedCode.isNotBlank()) {
                TextButton(onClick = { onSelectCode("") }) {
                    Text(stringResource(R.string.wallet_dialog_clear))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.pass_cancel))
            }
        },
    )
}
