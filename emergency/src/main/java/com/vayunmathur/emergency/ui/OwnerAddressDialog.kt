package com.vayunmathur.emergency.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.emergency.R
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

/**
 * Chooses which of a picked contact's postal addresses to save as the owner's
 * address. Shown only when the contact has several; zero or one address saves
 * without asking.
 */
@Composable
fun OwnerAddressDialog(
    name: String,
    addresses: List<String>,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val selectLabel = stringResource(R.string.select_address_action)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.owner_address_chooser_title, name),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
        },
        text = {
            LazyColumn {
                itemsIndexed(addresses, key = { index, address -> "$index-$address" }) { _, address ->
                    ListItem(
                        headlineContent = {
                            Text(
                                text = address,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier =
                            Modifier
                                .heightIn(min = 48.dp)
                                .clickable(
                                    role = Role.Button,
                                    onClickLabel = selectLabel,
                                ) { onConfirm(address) },
                    )
                }
            }
        },
        confirmButton = { },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.sos_cancel))
            }
        },
    )
}
