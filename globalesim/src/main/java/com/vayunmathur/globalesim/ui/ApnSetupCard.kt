package com.vayunmathur.globalesim.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.globalesim.R
import com.vayunmathur.globalesim.domain.ApnConfig
import com.vayunmathur.globalesim.domain.ApnField
import com.vayunmathur.globalesim.domain.ApnFieldKey
import com.vayunmathur.globalesim.platform.openApnSettings
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExpandVisibility
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCopy
import com.vayunmathur.library.ui.IconKeyboardArrowDown
import com.vayunmathur.library.ui.IconKeyboardArrowUp
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.animatedColor
import com.vayunmathur.library.ui.animatedDp
import com.vayunmathur.library.ui.rememberMessenger

private const val TAG = "ApnSetupCard"
private val MIN_TOUCH_TARGET = 48.dp
private val BUTTON_ICON_SIZE = 18.dp

/**
 * Expandable Connection & APN setup helper on the Purchase tab: displays the
 * exact manual APN fields with 1-tap copy actions for typed values, a 1-tap
 * button to open Android APN settings (with safe fallbacks), and plain-language
 * connection tips (Data Roaming and keeping enough credit for 1 GB).
 */
@Composable
fun ApnSetupCard(
    modifier: Modifier = Modifier,
    initialExpanded: Boolean = false,
    onOpenApnSettings: (() -> Boolean)? = null,
    onCopyValue: ((label: String, value: String) -> Boolean)? = null,
) {
    val context = LocalContext.current
    val messenger = rememberMessenger()
    val copyFailedMessage = stringResource(R.string.apn_copy_failed)
    val settingsUnavailableMessage = stringResource(R.string.apn_settings_unavailable)
    var expanded by rememberSaveable { mutableStateOf(initialExpanded) }

    val collapsedColor = MaterialTheme.colorScheme.surfaceVariant
    val expandedColor = MaterialTheme.colorScheme.secondaryContainer
    val headerColor = animatedColor(if (expanded) expandedColor else collapsedColor)
    val bottomRadius = animatedDp(if (expanded) 4.dp else 16.dp)
    val stateLabel =
        stringResource(if (expanded) R.string.apn_setup_expanded else R.string.apn_setup_collapsed)
    val clickActionLabel =
        stringResource(if (expanded) R.string.apn_setup_collapse else R.string.apn_setup_expand)

    val handleOpenSettings: () -> Unit = {
        val opened = onOpenApnSettings?.invoke() ?: openApnSettings(context)
        if (!opened) {
            messenger.show(settingsUnavailableMessage)
        }
    }
    val handleCopyField: (String, String, String) -> Unit = { label, value, copiedMessage ->
        val copied = onCopyValue?.invoke(label, value) ?: copyApnValue(context, label, value)
        messenger.show(if (copied) copiedMessage else copyFailedMessage)
    }

    Column(modifier.fillMaxWidth()) {
        Surface(
            onClick = { expanded = !expanded },
            modifier =
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = MIN_TOUCH_TARGET)
                    .semantics {
                        stateDescription = stateLabel
                        onClick(label = clickActionLabel) {
                            expanded = !expanded
                            true
                        }
                    },
            shape =
                RoundedCornerShape(
                    topStart = 16.dp,
                    topEnd = 16.dp,
                    bottomStart = bottomRadius,
                    bottomEnd = bottomRadius,
                ),
            color = headerColor,
        ) {
            ListItem(
                leadingContent = {
                    IconSettings(modifier = Modifier.clearAndSetSemantics {})
                },
                content = {
                    Text(
                        text = stringResource(R.string.apn_setup_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                supportingContent = {
                    Text(
                        text = stringResource(R.string.apn_setup_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailingContent = {
                    if (expanded) {
                        IconKeyboardArrowUp(modifier = Modifier.clearAndSetSemantics {})
                    } else {
                        IconKeyboardArrowDown(modifier = Modifier.clearAndSetSemantics {})
                    }
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }
        ExpandVisibility(visible = expanded) {
            Column {
                Spacer(Modifier.height(2.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape =
                        RoundedCornerShape(
                            topStart = 4.dp,
                            topEnd = 4.dp,
                            bottomStart = 16.dp,
                            bottomEnd = 16.dp,
                        ),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.apn_setup_intro),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        ApnFieldsTable(onCopyField = handleCopyField)
                        FilledTonalButton(
                            onClick = handleOpenSettings,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = MIN_TOUCH_TARGET),
                        ) {
                            IconSettings(
                                modifier = Modifier.size(BUTTON_ICON_SIZE).clearAndSetSemantics {},
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.apn_open_settings),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        ConnectionTipsSection()
                    }
                }
            }
        }
    }
}

@Composable
private fun ApnFieldsTable(onCopyField: (label: String, value: String, copiedMessage: String) -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            ApnConfig.fields.forEachIndexed { index, field ->
                if (index > 0) {
                    HorizontalDivider()
                }
                ApnFieldRow(field = field, onCopyField = onCopyField)
            }
        }
    }
}

@Composable
private fun ApnFieldRow(
    field: ApnField,
    onCopyField: (label: String, value: String, copiedMessage: String) -> Unit,
) {
    val label = apnFieldLabel(field.key)
    val copiedMessage = stringResource(R.string.apn_value_copied, label)
    val copyDescription = stringResource(R.string.apn_copy_field, label)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = if (field.copyable) 4.dp else 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .semantics(mergeDescendants = true) {},
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = field.value,
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (field.copyable) {
            IconButton(
                onClick = { onCopyField(label, field.value, copiedMessage) },
                modifier =
                    Modifier
                        .defaultMinSize(minWidth = MIN_TOUCH_TARGET, minHeight = MIN_TOUCH_TARGET)
                        .semantics { contentDescription = copyDescription },
            ) {
                IconCopy(modifier = Modifier.clearAndSetSemantics {})
            }
        }
    }
}

@Composable
private fun ConnectionTipsSection() {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.apn_tips_title),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.semantics { heading() },
        )
        TipLine(text = stringResource(R.string.apn_tip_roaming))
        TipLine(text = stringResource(R.string.apn_tip_credit))
    }
}

@Composable
private fun TipLine(text: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "•",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.clearAndSetSemantics {},
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun apnFieldLabel(key: ApnFieldKey): String =
    when (key) {
        ApnFieldKey.NAME -> stringResource(R.string.apn_field_name)
        ApnFieldKey.APN -> stringResource(R.string.apn_field_apn)
        ApnFieldKey.APN_TYPE -> stringResource(R.string.apn_field_type)
        ApnFieldKey.APN_PROTOCOL -> stringResource(R.string.apn_field_protocol)
        ApnFieldKey.APN_ROAMING_PROTOCOL -> stringResource(R.string.apn_field_roaming_protocol)
        ApnFieldKey.NETWORK_TYPE -> stringResource(R.string.apn_field_network_type)
    }

private fun copyApnValue(
    context: Context,
    label: String,
    value: String,
): Boolean {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
    val clip = ClipData.newPlainText(label, value)
    return try {
        clipboard.setPrimaryClip(clip)
        true
    } catch (expected: SecurityException) {
        Log.error(TAG, "Clipboard access denied while copying APN value", expected)
        false
    } catch (expected: IllegalStateException) {
        Log.error(TAG, "Clipboard unavailable while copying APN value", expected)
        false
    }
}
