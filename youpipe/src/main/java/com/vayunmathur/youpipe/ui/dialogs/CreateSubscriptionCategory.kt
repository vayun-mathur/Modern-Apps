package com.vayunmathur.youpipe.ui.dialogs

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.vayunmathur.library.image.ImageRequest
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.Checkbox
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.youpipe.R
import com.vayunmathur.youpipe.Route
import com.vayunmathur.youpipe.data.Subscription
import com.vayunmathur.youpipe.network.decodeHtml
import com.vayunmathur.youpipe.platform.YouPipeViewModel
import com.vayunmathur.youpipe.ui.LongSetSaver
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateSubscriptionCategory(backStack: NavBackStack<Route>, youPipeViewModel: YouPipeViewModel, id: String?) {
    val subscriptions by youPipeViewModel.subscriptions.collectAsState()
    val categories by youPipeViewModel.subscriptionCategories.collectAsState()
    val initialSelected by remember(id) {
        youPipeViewModel.subscriptionsInCategory(id ?: "")
    }.collectAsState(initial = emptyList())
    val coroutineScope = rememberCoroutineScope()

    CreateSubscriptionCategoryDialogContent(
        editingId = id,
        subscriptions = subscriptions,
        categoryNames = categories.map { it.category },
        initialSelectedIds = initialSelected.map { it.id }.toSet(),
        onSubmit = { name, selectedIds ->
            coroutineScope.launch {
                youPipeViewModel.replaceCategory(id, name, selectedIds)
                backStack.pop()
            }
        },
        onDismiss = { backStack.pop() },
    )
}

/** The stateless category form, rendered directly by screenshot captures and tests. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CreateSubscriptionCategoryDialogContent(
    editingId: String?,
    subscriptions: List<Subscription>,
    categoryNames: List<String>,
    initialSelectedIds: Set<Long>,
    onSubmit: (name: String, selectedIds: List<Long>) -> Unit,
    onDismiss: () -> Unit,
) {
    var categoryName by rememberSaveable(editingId) { mutableStateOf(editingId ?: "") }
    var selectedIds by rememberSaveable(editingId, stateSaver = LongSetSaver) {
        mutableStateOf(initialSelectedIds)
    }
    var hasEditedSelection by rememberSaveable(editingId) { mutableStateOf(false) }
    LaunchedEffect(initialSelectedIds) {
        if (!hasEditedSelection) {
            selectedIds = initialSelectedIds
        }
    }
    val trimmed = categoryName.trim()
    val context = LocalContext.current

    Dialog(onDismiss) {
        Card {
            Column(Modifier.padding(16.dp)) {
                if (editingId == null) {
                    Text(
                        stringResource(R.string.title_create_subscription_category),
                        style = MaterialTheme.typography.titleLarge,
                    )
                } else {
                    Text(
                        stringResource(R.string.title_update_subscription_category),
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    categoryName,
                    { categoryName = it },
                    label = { Text(stringResource(R.string.label_category_name)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.label_select_subscriptions))
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(subscriptions, key = { it.id }) { subscription ->
                        ListItem(
                            trailingContent = {
                                Checkbox(
                                    subscription.id in selectedIds,
                                    {
                                        hasEditedSelection = true
                                        selectedIds = if (subscription.id in selectedIds) {
                                            selectedIds - subscription.id
                                        } else {
                                            selectedIds + subscription.id
                                        }
                                    },
                                )
                            },
                            leadingContent = {
                                AsyncImage(
                                    model = ImageRequest.Builder(context)
                                        .data(subscription.avatarURL)
                                        .memoryCacheKey("sub-avatar-${subscription.id}")
                                        .build(),
                                    contentDescription = null,
                                    Modifier.size(24.dp).clip(CircleShape),
                                )
                            },
                        ) {
                            Text(
                                subscription.name.decodeHtml(),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Button(
                    { onSubmit(trimmed, selectedIds.toList()) },
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    enabled = trimmed.isNotEmpty() && selectedIds.isNotEmpty() &&
                        (trimmed == editingId || trimmed !in categoryNames),
                ) {
                    if (editingId == null) {
                        Text(stringResource(UiR.string.create))
                    } else {
                        Text(stringResource(R.string.action_update))
                    }
                }
            }
        }
    }
}
