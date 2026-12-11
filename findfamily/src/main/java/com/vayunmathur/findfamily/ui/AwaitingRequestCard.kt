package com.vayunmathur.findfamily.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.ui.dialogs.encodeBase26
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.Text

@Composable
fun AwaitingRequestCard(id: Long, onAccept: () -> Unit) {
    val encodedId = id.encodeBase26()
    val acceptDesc = stringResource(R.string.accept_request_content_description, encodedId)
    Card {
        ListItem(
            {
                Text(
                    stringResource(R.string.request_from, encodedId),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            trailingContent = {
                IconButton(
                    onClick = onAccept,
                    modifier = Modifier.semantics { contentDescription = acceptDesc },
                ) {
                    IconAdd()
                }
            },
        )
    }
}
