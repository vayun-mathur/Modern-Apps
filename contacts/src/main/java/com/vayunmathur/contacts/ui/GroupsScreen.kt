package com.vayunmathur.contacts.ui

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.R as UiR
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExpandVisibility
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.animatedColor
import com.vayunmathur.library.ui.animatedDp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.Route
import com.vayunmathur.contacts.platform.ContactViewModel
import com.vayunmathur.contacts.platform.ContactsActions
import com.vayunmathur.contacts.platform.GroupWithContacts
import com.vayunmathur.contacts.platform.GroupsUiState
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.IconGroup
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.OverflowMenu
import com.vayunmathur.library.util.NavBackStack
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * The groups page, with no dependency on the ViewModel so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`, which is where the store listing images come from.
 *
 * [expandGroupId] starts one group expanded; the app passes the group it navigated to, and
 * previews use it to capture the expanded state without driving the UI.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupsScreen(state: GroupsUiState, actions: ContactsActions, expandGroupId: Long? = null) {
    val expandedGroups = rememberSaveable(
        saver = listSaver(
            save = { it.toList() },
            restore = { it.toMutableStateList() },
        ),
    ) {
        val list = mutableStateListOf<Long>()
        expandGroupId?.let { list.add(it) }
        list
    }
    val expandedDescription = stringResource(R.string.group_expanded)
    val collapsedDescription = stringResource(R.string.group_collapsed)
    androidx.compose.runtime.LaunchedEffect(expandGroupId) {
        expandGroupId?.let { if (it !in expandedGroups) expandedGroups.add(it) }
    }

    LazyListScaffold(
        isRefreshing = state.isLoading,
        floatingActionButton = {
            FloatingActionButton(onClick = { actions.openAddGroup() }) {
                IconAdd()
            }
        },
        horizontalPadding = 8.dp,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
            if (state.groups.isEmpty()) {
                item(key = "groups-empty") {
                    if (state.isLoading) {
                        Box(modifier = Modifier.fillParentMaxSize())
                    } else {
                        EmptyState(
                            title = stringResource(R.string.no_groups_yet),
                            modifier = Modifier.fillParentMaxSize(),
                            message = stringResource(R.string.no_groups_yet_message),
                            icon = { IconGroup() },
                        )
                    }
                }
            }

            state.groups.forEach { (group, contactsInGroup) ->
                val isExpanded = group.id in expandedGroups
                // Combine each group's header + (optional) expanded contacts
                // into ONE item so we can animate the header color + bottom-corner
                // radius alongside the contacts list's expand/collapse without the
                // LazyColumn swapping items underneath us mid-animation.
                item(key = "group-${group.id}") {
                    val attachContacts = isExpanded && contactsInGroup.isNotEmpty()

                    val collapsedColor = MaterialTheme.colorScheme.surfaceVariant
                    val expandedColor = MaterialTheme.colorScheme.secondaryContainer
                    val headerColor = animatedColor(
                        if (attachContacts) expandedColor else collapsedColor
                    )
                    val bottomRadius = animatedDp(if (attachContacts) 4.dp else 16.dp)
                    val headerShape = RoundedCornerShape(
                        topStart = 16.dp, topEnd = 16.dp,
                        bottomStart = bottomRadius, bottomEnd = bottomRadius,
                    )

                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Column(Modifier.widthIn(max = DesktopContentMaxWidth).fillMaxWidth()) {
                        Surface(
                            onClick = {
                                if (isExpanded) {
                                    expandedGroups.remove(group.id)
                                } else {
                                    expandedGroups.add(group.id)
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics {
                                    stateDescription = if (isExpanded) expandedDescription else collapsedDescription
                                },
                            shape = headerShape,
                            color = headerColor,
                        ) {
                            ListItem(
                                content = {
                                    Text(
                                        text = group.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                supportingContent = {
                                    Text(
                                        text = pluralStringResource(
                                            R.plurals.contacts_count,
                                            contactsInGroup.size,
                                            contactsInGroup.size,
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                leadingContent = {
                                    Box(
                                        modifier = Modifier
                                            .size(50.dp)
                                            .background(
                                                color = getAvatarColor(group.id),
                                                shape = CircleShape
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        IconGroup(
                                            tint = Color.White
                                        )
                                    }
                                },
                                trailingContent = {
                                    OverflowMenu(icon = { IconMoreVert() }) {
                                        Item(
                                            text = stringResource(UiR.string.rename),
                                            leadingIcon = { IconEdit() },
                                            onClick = { actions.openRenameGroup(group.id) }
                                        )
                                        Item(
                                            text = stringResource(UiR.string.delete),
                                            leadingIcon = { IconDelete() },
                                            onClick = { actions.openDeleteGroup(group.id) }
                                        )
                                    }
                                },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent))
                        }

                        // Animate the contacts list expanding/collapsing in
                        // sync with the header's shape+color animation. The
                        // 2dp gap is part of the visible block so it appears
                        // and disappears with the list rather than leaving a
                        // gap when collapsed.
                        ExpandVisibility(visible = attachContacts) {
                            Column {
                                Spacer(Modifier.height(2.dp))
                                GroupedContactSection(
                                    count = contactsInGroup.size,
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    topAttached = true,
                                ) { idx ->
                                    val contact = contactsInGroup[idx]
                                    ContactItem(
                                        contact = contact,
                                        isSelected = false,
                                        showAccountLabels = false,
                                        decodePhoto = actions::decodePhoto,
                                        embeddedInCard = true,
                                        onClick = { actions.openContact(contact) }
                                    )
                                }
                            }
                        }
                    }
                    }
                }
            }
    }
}
