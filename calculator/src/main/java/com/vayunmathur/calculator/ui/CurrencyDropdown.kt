package com.vayunmathur.calculator.ui
// SCAFFOLD SEARCH EXCEPTION: dropdown-local currency filter inside the unit-picker menu; no scaffold host

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.calculator.R
import com.vayunmathur.calculator.domain.CurrencySearch
import com.vayunmathur.calculator.domain.UnitDef
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconArrowDropDown
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconClear
import com.vayunmathur.library.ui.IconHistory
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.SelectableDropdownMenuItem
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberIs24Hour
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import java.util.Locale
import kotlin.time.Clock
import kotlin.time.Instant

private val DROPDOWN_MIN_WIDTH = 280.dp
private val DROPDOWN_MAX_WIDTH = 360.dp
private val DROPDOWN_HORIZONTAL_MARGIN = 36.dp
private val DROPDOWN_CHROME_RESERVE = 216.dp
private val DROPDOWN_LIST_MIN_HEIGHT = 240.dp
private val SEARCH_FIELD_RADIUS = 12.dp
private val TIMESTAMP_ICON_SIZE = 16.dp

/**
 * Currency selector dropdown with multi-field search (code, currency name, country/region)
 * and a last-updated exchange-rate timestamp pinned above the scrollable currency list.
 */
@Composable
internal fun CurrencyDropdown(
    label: String,
    units: List<UnitDef>,
    selectedToken: String,
    updatedAtMillis: Long?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val selected = units.firstOrNull { it.token == selectedToken }
    val selectedLabel = selected?.name ?: selected?.symbol.orEmpty()
    val dismiss: () -> Unit = {
        expanded = false
        query = ""
    }

    val density = LocalDensity.current
    val containerSize = LocalWindowInfo.current.containerSize
    val containerWidthDp = with(density) { containerSize.width.toDp() }
    val containerHeightDp = with(density) { containerSize.height.toDp() }
    val dropdownWidth =
        (containerWidthDp - DROPDOWN_HORIZONTAL_MARGIN).coerceIn(DROPDOWN_MIN_WIDTH, DROPDOWN_MAX_WIDTH)
    val listMaxHeight =
        (containerHeightDp - DROPDOWN_CHROME_RESERVE).coerceAtLeast(DROPDOWN_LIST_MIN_HEIGHT)

    Box(modifier) {
        OutlinedButton(
            onClick = { expanded = true },
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .semantics { contentDescription = "$label: $selectedLabel" },
        ) {
            Text(
                selected?.symbol.orEmpty(),
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Start,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconArrowDropDown()
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = dismiss,
            modifier = Modifier.width(dropdownWidth),
        ) {
            CurrencyPickerMenuContent(
                units = units,
                selectedToken = selectedToken,
                query = query,
                onQueryChange = { query = it },
                updatedAtMillis = updatedAtMillis,
                listMaxHeight = listMaxHeight,
                onSelect = { token ->
                    onSelect(token)
                    dismiss()
                },
                onDismiss = dismiss,
            )
        }
    }
}

@Composable
internal fun CurrencyPickerMenuContent(
    units: List<UnitDef>,
    selectedToken: String,
    query: String,
    onQueryChange: (String) -> Unit,
    updatedAtMillis: Long?,
    listMaxHeight: Dp,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    nowMillis: Long = Clock.System.now().toEpochMilliseconds(),
) {
    val focusManager = LocalFocusManager.current
    val filteredUnits = remember(units, query) { CurrencySearch.filter(units, query) }
    val listScrollState = rememberScrollState()
    LaunchedEffect(query) { listScrollState.scrollTo(0) }

    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.sm, vertical = Spacing.sm),
        placeholder = {
            Text(
                text = stringResource(R.string.currency_search_placeholder),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        leadingIcon = { IconSearch(tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        trailingIcon = {
            val actionDesc =
                if (query.isNotEmpty()) {
                    stringResource(R.string.currency_clear_search)
                } else {
                    stringResource(R.string.close)
                }
            IconButton(
                onClick = { if (query.isNotEmpty()) onQueryChange("") else onDismiss() },
            ) {
                IconClear(
                    contentDescription = actionDesc,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(SEARCH_FIELD_RADIUS),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
    )

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

    if (updatedAtMillis != null) {
        RatesUpdatedHeader(updatedAtMillis = updatedAtMillis, nowMillis = nowMillis)
    }

    if (filteredUnits.isEmpty()) {
        Text(
            text = stringResource(R.string.currency_no_matches),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(Spacing.lg),
        )
    } else {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = listMaxHeight)
                    .verticalScroll(listScrollState),
        ) {
            filteredUnits.forEach { unit ->
                key(unit.token) {
                    SelectableDropdownMenuItem(
                        selected = unit.token == selectedToken,
                        onClick = { onSelect(unit.token) },
                        text = {
                            Text(
                                "${unit.symbol} — ${unit.name}",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        selectedLeadingIcon = { IconCheck() },
                    )
                }
            }
        }
    }
}

@Composable
private fun RatesUpdatedHeader(
    updatedAtMillis: Long,
    nowMillis: Long = Clock.System.now().toEpochMilliseconds(),
) {
    val is24Hour = rememberIs24Hour()
    val todayLabel = stringResource(R.string.today)
    val yesterdayLabel = stringResource(R.string.currency_yesterday)
    val formatted =
        remember(updatedAtMillis, nowMillis, is24Hour, todayLabel, yesterdayLabel) {
            formatCurrencyUpdatedTimestamp(
                updatedAtMillis = updatedAtMillis,
                nowMillis = nowMillis,
                todayLabel = todayLabel,
                yesterdayLabel = yesterdayLabel,
                is24Hour = is24Hour,
            )
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.md, vertical = Spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconHistory(
            modifier = Modifier.size(TIMESTAMP_ICON_SIZE),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(R.string.currency_rates_updated, formatted),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Formats an exchange-rate refresh instant relative to [nowMillis]:
 * `"Today, 09:51"`, `"Yesterday, 09:51"`, `"Dec 11, 09:51"`, or `"Dec 11, 2025, 09:51"`
 * (honouring [is24Hour] and [locale]).
 */
internal fun formatCurrencyUpdatedTimestamp(
    updatedAtMillis: Long,
    nowMillis: Long,
    todayLabel: String,
    yesterdayLabel: String,
    is24Hour: Boolean,
    zone: TimeZone = TimeZone.currentSystemDefault(),
    locale: Locale = Locale.getDefault(),
): String {
    val updated = Instant.fromEpochMilliseconds(updatedAtMillis).toLocalDateTime(zone)
    val today = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone).date
    val yesterday = today.minus(1, DateTimeUnit.DAY)
    val dayPart =
        when (updated.date) {
            today -> todayLabel
            yesterday -> yesterdayLabel
            else ->
                if (updated.date.year == today.year) {
                    DateString.monthDayShort(updated.date, locale)
                } else {
                    DateString.monthDayYear(updated.date, locale)
                }
        }
    val timePart = DateString.time(updated.time, is24Hour, locale)
    return "$dayPart, $timePart"
}
