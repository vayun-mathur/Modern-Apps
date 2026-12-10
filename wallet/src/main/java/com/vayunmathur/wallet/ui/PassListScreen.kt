
package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.domain.PassField
import com.vayunmathur.wallet.domain.isExpired

/** Stored passes, grouped by kind, upcoming relevant dates first. */
@Composable
fun PassListScreen(
    passes: List<Pass>,
    decodeFields: (String) -> List<PassField>,
    onImport: () -> Unit,
    onPassClick: (Pass) -> Unit,
) {
    AppScaffold(
        title = stringResource(R.string.app_name),
        floatingActionButton = {
            FloatingActionButton(onClick = onImport) { IconAdd() }
        },
    ) { padding ->
        if (passes.isEmpty()) {
            Column(Modifier.padding(padding).padding(16.dp)) {
                Text(stringResource(R.string.pass_list_empty))
            }
        } else {
            val now = System.currentTimeMillis()
            LazyColumn(
                modifier = Modifier.padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                passes.groupBy { it.kind }.forEach { (kind, group) ->
                    item(key = "header-$kind") {
                        Text(kindLabel(kind), style = MaterialTheme.typography.titleMedium)
                    }
                    items(group, key = { it.id }) { pass ->
                        val expired = isExpired(pass.expirationDate, now)
                        Card(
                            onClick = { onPassClick(pass) },
                            modifier = Modifier.alpha(if (expired) 0.55f else 1f),
                        ) {
                            ListItem(
                                headlineContent = {
                                    Text(pass.logoText.ifBlank { pass.description }.ifBlank { pass.organizationName })
                                },
                                supportingContent = {
                                    Column {
                                        Text(pass.organizationName)
                                        val primary = decodeFields(pass.primaryFieldsJson)
                                        if (primary.isNotEmpty()) {
                                            Text(
                                                primary.joinToString(" · ") { field ->
                                                    listOf(
                                                        field.label,
                                                        field.value,
                                                    ).filter { it.isNotBlank() }.joinToString(": ")
                                                },
                                            )
                                        }
                                        if (expired) Text(stringResource(R.string.pass_expired))
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun kindLabel(kind: String): String =
    when (kind) {
        "BOARDING_PASS" -> "Boarding passes"
        "EVENT_TICKET" -> "Event tickets"
        "COUPON" -> "Coupons"
        "STORE_CARD" -> "Store cards"
        else -> "Passes"
    }
