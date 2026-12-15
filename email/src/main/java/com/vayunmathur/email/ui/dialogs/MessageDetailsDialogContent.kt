package com.vayunmathur.email.ui.dialogs

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.email.R
import com.vayunmathur.email.data.accountColor
import com.vayunmathur.email.ui.DetailItem
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconInbox
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ModalBottomSheet
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberModalBottomSheetState

/** Stateless message-details sheet shown by the MessageDetailsDialog route. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageDetailsDialogContent(
    accountEmail: String,
    senderName: String,
    senderEmail: String,
    date: String,
    folderName: String,
    toEmail: String,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        MessageDetailsSheetBody(
            accountEmail = accountEmail,
            senderName = senderName,
            senderEmail = senderEmail,
            date = date,
            folderName = folderName,
            toEmail = toEmail,
        )
    }
}

@Composable
internal fun MessageDetailsSheetBody(
    accountEmail: String,
    senderName: String,
    senderEmail: String,
    date: String,
    folderName: String,
    toEmail: String,
) {
    val avatarColor = Color(accountColor(accountEmail))
    Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp).fillMaxWidth()) {
        Text(
            text = date,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.End),
        )
        DetailItem(label = stringResource(R.string.from_label), name = senderName, email = senderEmail, avatarColor = avatarColor)
        DetailItem(
            label = stringResource(R.string.to_label),
            name = stringResource(R.string.me_label),
            email = toEmail,
            avatarColor = MaterialTheme.colorScheme.surfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconInbox(modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Text(
                text = folderName,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(32.dp))
    }
}
