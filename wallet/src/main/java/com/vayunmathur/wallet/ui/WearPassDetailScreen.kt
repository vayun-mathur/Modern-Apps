package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.IconMobileArrowRight
import com.vayunmathur.library.wearlink.WearListScaffold
import com.vayunmathur.library.wearlink.wallet.WearPass
import com.vayunmathur.library.wearlink.wallet.isExpiredAt
import com.vayunmathur.library.wearlink.wearOpenOnPhoneItem
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.WearWalletStore
import com.vayunmathur.wallet.sync.WearLinkBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val TAG = "WearPassDetailScreen"

/** One pass from the local store (offline-safe). */
@Composable
fun WearPassDetailScreen(
    store: WearWalletStore,
    passId: String,
) {
    val passes by store.passes.collectAsState()
    WearPassDetailContent(pass = passes.firstOrNull { it.id == passId }, nowMs = System.currentTimeMillis())
}

/**
 * Stateless pass body: fields plus a large barcode rendered on the watch
 * (the point of the watch experience). The only action is the standard
 * open-on-phone conduit action, last; no phone-directed text otherwise.
 */
@Composable
internal fun WearPassDetailContent(
    pass: WearPass?,
    nowMs: Long,
) {
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    WearListScaffold(
        title = stringResource(R.string.app_name),
        state = listState,
    ) {
        if (pass == null) {
            item {
                Text(
                    stringResource(R.string.wear_no_passes),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            val expired = pass.isExpiredAt(nowMs)
            item {
                Text(
                    pass.logoText.ifBlank { pass.description }.ifBlank { pass.organizationName },
                    style = MaterialTheme.typography.title3,
                    textAlign = TextAlign.Center,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .alpha(if (expired) 0.6f else 1f)
                            .semantics { heading() },
                )
            }
            if (pass.organizationName.isNotBlank()) {
                item {
                    Text(
                        pass.organizationName,
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    )
                }
            }
            if (expired) {
                item {
                    Text(
                        stringResource(R.string.pass_expired),
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    )
                }
            }
            val fields = pass.primaryFields + pass.secondaryFields + pass.otherFields
            fields.forEach { field ->
                item {
                    Text(
                        listOf(field.label, field.value).filter { it.isNotBlank() }.joinToString(": "),
                        style = MaterialTheme.typography.body2,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                    )
                }
            }
            if (pass.barcodeMessage.isNotBlank()) {
                item { PassBarcode(pass.barcodeFormat, pass.barcodeMessage) }
            }
            wearOpenOnPhoneItem(
                onClick = {
                    scope.launch {
                        runCatching {
                            WearLinkBridge.get(context).sendMessage(
                                "/wallet/open-on-phone",
                                pass.id.encodeToByteArray(),
                            )
                        }.onFailure { e ->
                            if (e is CancellationException) throw e
                            Log.status(TAG, "failed sending open-on-phone request", e)
                        }
                    }
                },
                icon = { IconMobileArrowRight(tint = LocalContentColor.current) },
            )
        }
    }
}
