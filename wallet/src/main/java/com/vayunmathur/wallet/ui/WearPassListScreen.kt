package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.library.wearlink.wallet.WearPass
import com.vayunmathur.library.wearlink.wallet.isExpiredAt
import com.vayunmathur.library.wearlink.wallet.orderWearPasses
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.WearWalletStore

/** Round-screen pass list from the local store (offline-safe). */
@Composable
fun WearPassListScreen(
    store: WearWalletStore,
    onOpenPass: (String) -> Unit,
) {
    val passes by store.passes.collectAsState()
    WearPassListContent(passes = passes, nowMs = System.currentTimeMillis(), onOpenPass = onOpenPass)
}

/** Stateless list body: passes are a parameter, so previews render literal fixtures. */
@Composable
internal fun WearPassListContent(
    passes: List<WearPass>,
    nowMs: Long,
    onOpenPass: (String) -> Unit,
) {
    val listState = rememberScalingLazyListState()
    val ordered = orderWearPasses(passes, nowMs)
    ScalingLazyColumn(state = listState) {
        item {
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.title3,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).semantics { heading() },
            )
        }
        if (ordered.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.wear_no_passes),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            items(ordered, key = { it.id }) { pass ->
                val expired = pass.isExpiredAt(nowMs)
                Chip(
                    onClick = { onOpenPass(pass.id) },
                    label = {
                        Text(
                            pass.logoText.ifBlank { pass.description }.ifBlank { pass.organizationName },
                            maxLines = 1,
                        )
                    },
                    secondaryLabel = {
                        val primary =
                            pass.primaryFields.joinToString(" · ") { field ->
                                listOf(field.label, field.value).filter { it.isNotBlank() }.joinToString(": ")
                            }
                        Text(if (expired) stringResource(R.string.pass_expired) else primary, maxLines = 1)
                    },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).alpha(if (expired) 0.55f else 1f),
                )
            }
        }
    }
}
