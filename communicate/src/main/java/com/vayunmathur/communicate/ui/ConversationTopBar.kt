package com.vayunmathur.communicate.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.CommunicateLine
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.sharedText

@Composable
internal fun ConversationTitle(
    threadId: Long,
    isGroup: Boolean,
    groupTitle: String?,
    title: String,
    groupSubtitle: String?,
    address: String,
    line: CommunicateLine,
    isPeerTyping: Boolean = false,
    onOpenContact: (() -> Unit)? = null,
) {
    val displayTitle = if (isGroup) (groupTitle ?: title) else title
    val titleModifier = if (!isGroup && onOpenContact != null) {
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onOpenContact)
    } else {
        Modifier
    }
    Column(modifier = titleModifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                displayTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .sharedText("communicate-thread-title-$threadId"),
            )
            LineBadge(line, modifier = Modifier.padding(start = 8.dp))
        }
        if (isPeerTyping && !isGroup) {
            Text(
                stringResource(R.string.rcs_typing),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        } else if (isGroup) {
            groupSubtitle?.let { subtitle ->
                Text(
                    subtitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else if (address.isNotBlank() && title != address) {
            Text(
                address,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
