package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCopy
import com.vayunmathur.library.ui.IconVisibilityOff
import com.vayunmathur.library.ui.IconVisible
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.domain.IdentityRules

/**
 * Detail-screen row for sensitive numbers (Passport #, License #, National ID #,
 * Tax/Social ID #, Traveler #, Gift Card PIN): masked by default (`••••1234`)
 * with an eye reveal toggle and a one-tap copy action.
 */
@Composable
fun MaskedFieldRow(
    label: String,
    rawValue: String,
    onCopy: (String, String) -> Unit,
    initialRevealed: Boolean = false,
) {
    if (rawValue.isBlank()) return
    var revealed by rememberSaveable(label, rawValue) { mutableStateOf(initialRevealed) }
    val shownText = if (revealed) rawValue else IdentityRules.maskSensitiveNumber(rawValue)
    val toggleDesc =
        if (revealed) stringResource(R.string.sensitive_hide) else stringResource(R.string.sensitive_reveal)
    val copyDesc = stringResource(R.string.pass_copy_field, label)
    ListItem(
        headlineContent = { Text(shownText) },
        supportingContent = { Text(label) },
        trailingContent = {
            Row {
                IconButton(
                    onClick = { revealed = !revealed },
                    modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = toggleDesc },
                ) {
                    if (revealed) IconVisibilityOff(Modifier.size(18.dp)) else IconVisible(Modifier.size(18.dp))
                }
                IconButton(
                    onClick = { onCopy(label, rawValue) },
                    modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = copyDesc },
                ) {
                    IconCopy(Modifier.size(18.dp))
                }
            }
        },
    )
}
