package com.vayunmathur.wallet.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconGlobe
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.domain.IsoCountries

/**
 * Strictly structured read-only country selector field backed by `Route.CountryPickerDialog`
 * and the offline ISO-3166 catalog.
 */
@Composable
fun StructuredCountryField(
    label: String,
    countryCode: String,
    onPickCountry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val display =
        IsoCountries
            .displayName(countryCode)
            .ifBlank { stringResource(R.string.country_not_set) }
    Box(modifier = modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = display,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(label) },
            trailingIcon = {
                IconButton(onClick = onPickCountry) { IconGlobe() }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Box(
            modifier =
                Modifier
                    .matchParentSize()
                    .clickable(onClick = onPickCountry),
        )
    }
}
