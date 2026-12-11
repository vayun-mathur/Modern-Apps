package com.vayunmathur.contacts.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.data.WearSnapshot
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.wearlink.contacts.WearContact
import com.vayunmathur.library.wearlink.contacts.WearContactSearch

/**
 * Round-screen contact list over the locally synced copy: works fully offline.
 * Search is local (every token must match name/phone/email).
 */
@Composable
fun WearContactListScreen(
    snapshot: WearSnapshot,
    query: String,
    onQueryChange: (String) -> Unit,
    onContactClick: (WearContact) -> Unit,
) {
    val listState = rememberScalingLazyListState()
    val filtered = WearContactSearch.filter(snapshot.contacts, query)
    Scaffold(timeText = { TimeText() }) {
        ScalingLazyColumn(state = listState) {
            item {
                val searchLabel = stringResource(UiR.string.search)
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                    cursorBrush = SolidColor(MaterialTheme.colors.primary),
                    decorationBox = { inner ->
                        Box(
                            modifier = Modifier.heightIn(min = 48.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (query.isEmpty()) {
                                Text(
                                    text = searchLabel,
                                    color = Color.Gray,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            inner()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .semantics { contentDescription = searchLabel },
                )
            }
            if (filtered.isEmpty()) {
                item {
                    Text(
                        text = if (snapshot.contacts.isEmpty()) {
                            "No contacts yet.\nSync from phone."
                        } else {
                            "No matches"
                        },
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
            items(filtered, key = { it.id }) { contact ->
                val primaryText = contact.name.ifBlank {
                    contact.phones.firstOrNull() ?: stringResource(R.string.no_name)
                }
                val secondaryText = if (contact.name.isNotBlank()) {
                    contact.phones.firstOrNull()
                } else {
                    contact.phones.getOrNull(1) ?: contact.emails.firstOrNull()
                }
                Chip(
                    onClick = { onContactClick(contact) },
                    icon = {
                        WearContactAvatar(
                            contact,
                            Modifier.padding(2.dp).size(32.dp),
                        )
                    },
                    label = {
                        Text(
                            text = primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = secondaryText?.let { sub ->
                        {
                            Text(
                                text = sub,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
        }
    }
}
