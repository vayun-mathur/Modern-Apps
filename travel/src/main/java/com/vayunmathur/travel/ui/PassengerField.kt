package com.vayunmathur.travel.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.ResultEffect
import com.vayunmathur.travel.R
import com.vayunmathur.travel.Route

/**
 * Compact passenger field for the dropdown row: shows a person icon + total
 * count, pushing the `PassengerPickerDialog` route on tap. The edited mix
 * returns through the nav result registry under [resultKey].
 */
@Composable
fun PassengerField(
    mix: PassengerMix,
    onMix: (PassengerMix) -> Unit,
    backStack: NavBackStack<Route>,
    resultKey: String,
    modifier: Modifier = Modifier,
) {
    val currentOnMix by rememberUpdatedState(onMix)
    ResultEffect<PassengerMix>(resultKey) { picked -> currentOnMix(picked) }
    val desc = pluralStringResource(R.plurals.passengers_field_desc, mix.total, mix.total)
    Box(modifier) {
        Surface(
            onClick = {
                backStack.add(
                    Route.PassengerPickerDialog(
                        key = resultKey,
                        adults = mix.adults,
                        childAges = mix.childAges,
                        infantsInSeat = mix.infantsInSeat,
                        infantsOnLap = mix.infantsOnLap,
                    ),
                )
            },
            modifier =
                Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics(mergeDescendants = true) { contentDescription = desc },
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconPerson()
                Text("${mix.total}", style = MaterialTheme.typography.labelLarge)
                Text("▾", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
