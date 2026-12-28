package com.vayunmathur.auto.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.domain.CarUiFormatters
import com.vayunmathur.auto.platform.CallDirection
import com.vayunmathur.auto.platform.PhoneDirectorySnapshot
import com.vayunmathur.auto.platform.RecentCallItem
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconCall
import com.vayunmathur.library.ui.IconCallMade
import com.vayunmathur.library.ui.IconCallMissed
import com.vayunmathur.library.ui.IconCallReceived
import com.vayunmathur.library.ui.IconContacts
import com.vayunmathur.library.ui.IconDialpad
import com.vayunmathur.library.ui.IconHistory
import com.vayunmathur.library.ui.IconStar
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import java.text.DateFormat
import java.util.Date

/** Active tab inside the built-in Coolwalk Phone app (`Route.Phone`). */
enum class CarPhoneTab {
    FAVORITES,
    RECENTS,
    CONTACTS,
    DIALPAD,
}

/**
 * Built-in Coolwalk Phone / Dialer screen (`Route.Phone`):
 * Material top tab header with Phone badge and 4 icon-over-label tabs (**Favorites**,
 * **Recents**, **Contacts**, **Dialpad**), contact tile grid, directional recent
 * call rows, A–Z quick-jump contacts, and T9 car dialpad.
 */
@Composable
fun CarPhoneScreen(
    directory: PhoneDirectorySnapshot,
    onPlaceCall: (String) -> Unit,
    modifier: Modifier = Modifier,
    initialTab: CarPhoneTab = CarPhoneTab.FAVORITES,
) {
    val palette = LocalCarPalette.current
    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }

    Surface(modifier = modifier.fillMaxSize(), shape = LocalCarCardShape.current, color = palette.cardSurface) {
        Column(Modifier.fillMaxSize()) {
            PhoneHeaderTabs(activeTab = activeTab, onSelectTab = { activeTab = it })
            HorizontalDivider(thickness = 1.dp, color = palette.divider.copy(alpha = 0.6f))
            val bodyMod = Modifier.weight(1f).fillMaxWidth()
            when (activeTab) {
                CarPhoneTab.FAVORITES -> CarPhoneFavoritesPane(directory, onPlaceCall, bodyMod)
                CarPhoneTab.RECENTS -> PhoneRecentsBody(directory, onPlaceCall, bodyMod)
                CarPhoneTab.CONTACTS -> CarPhoneContactsPane(directory, onPlaceCall, bodyMod)
                CarPhoneTab.DIALPAD ->
                    CarPhoneDialpadPane(
                        onPlaceCall = onPlaceCall,
                        modifier = bodyMod,
                        contacts = directory.contacts,
                    )
            }
        }
    }
}

@Composable
private fun PhoneHeaderTabs(
    activeTab: CarPhoneTab,
    onSelectTab: (CarPhoneTab) -> Unit,
) {
    val palette = LocalCarPalette.current
    val indicatorColor = if (palette.dark) Color(0xFF3C484B) else Color(0xFFD3E3FD)
    Row(
        modifier = Modifier.fillMaxWidth().height(86.dp).padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(shape = CircleShape, color = palette.callAnswer, modifier = Modifier.size(44.dp)) {
            Box(contentAlignment = Alignment.Center) {
                IconCall(modifier = Modifier.size(24.dp), tint = palette.onCallAction)
            }
        }
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PhoneTabItem(
                label = stringResource(R.string.car_phone_tab_favorites),
                selected = activeTab == CarPhoneTab.FAVORITES,
                indicatorColor = indicatorColor,
                onClick = { onSelectTab(CarPhoneTab.FAVORITES) },
                icon = { tint -> IconStar(modifier = Modifier.size(26.dp), tint = tint) },
                modifier = Modifier.weight(1f),
            )
            PhoneTabItem(
                label = stringResource(R.string.car_phone_tab_recents),
                selected = activeTab == CarPhoneTab.RECENTS,
                indicatorColor = indicatorColor,
                onClick = { onSelectTab(CarPhoneTab.RECENTS) },
                icon = { tint -> IconHistory(modifier = Modifier.size(26.dp), tint = tint) },
                modifier = Modifier.weight(1f),
            )
            PhoneTabItem(
                label = stringResource(R.string.car_phone_tab_contacts),
                selected = activeTab == CarPhoneTab.CONTACTS,
                indicatorColor = indicatorColor,
                onClick = { onSelectTab(CarPhoneTab.CONTACTS) },
                icon = { tint -> IconContacts(modifier = Modifier.size(26.dp), tint = tint) },
                modifier = Modifier.weight(1f),
            )
            PhoneTabItem(
                label = stringResource(R.string.car_phone_tab_dialpad),
                selected = activeTab == CarPhoneTab.DIALPAD,
                indicatorColor = indicatorColor,
                onClick = { onSelectTab(CarPhoneTab.DIALPAD) },
                icon = { tint -> IconDialpad(modifier = Modifier.size(26.dp), tint = tint) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun PhoneTabItem(
    label: String,
    selected: Boolean,
    indicatorColor: Color,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalCarPalette.current
    val alpha = if (selected) 1f else PHONE_TAB_INACTIVE_ALPHA
    Column(
        modifier =
            modifier
                .clip(RoundedCornerShape(16.dp))
                .clickable(role = Role.Tab, onClick = onClick)
                .padding(vertical = 6.dp)
                .semantics { this.selected = selected },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Box(
            modifier =
                Modifier
                    .size(width = 72.dp, height = 40.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(if (selected) indicatorColor else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.alpha(alpha).clearAndSetSemantics {}) { icon(palette.primaryText) }
        }
        Text(
            text = label,
            fontSize = 17.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = palette.primaryText.copy(alpha = alpha),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PhoneRecentsBody(
    directory: PhoneDirectorySnapshot,
    onPlaceCall: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalCarPalette.current
    when {
        !directory.hasCallLogPermission ->
            PhoneCenteredMessage(stringResource(R.string.car_phone_permission_call_log), modifier)
        directory.recents.isEmpty() ->
            PhoneCenteredMessage(stringResource(R.string.car_phone_empty_recents), modifier)
        else ->
            LazyColumn(modifier = modifier, contentPadding = PaddingValues(bottom = 12.dp)) {
                itemsIndexed(directory.recents, key = { _, item -> item.id }) { index, item ->
                    RecentCallRow(item, index < directory.recents.lastIndex, { onPlaceCall(item.number) }, palette)
                }
            }
    }
}

@Composable
private fun RecentCallRow(
    item: RecentCallItem,
    showDivider: Boolean,
    onClick: () -> Unit,
    palette: CarPalette,
) {
    val formattedNumber = CarUiFormatters.formatDialedNumber(item.number)
    val displayTitle = item.name?.takeIf { it.isNotBlank() } ?: formattedNumber
    val directionText =
        when (item.direction) {
            CallDirection.INCOMING -> stringResource(R.string.car_phone_call_incoming)
            CallDirection.OUTGOING -> stringResource(R.string.car_phone_call_outgoing)
            CallDirection.MISSED -> stringResource(R.string.car_phone_call_missed)
        }
    val directionColor =
        when (item.direction) {
            CallDirection.MISSED -> Color(0xFFEA4335)
            CallDirection.INCOMING -> Color(0xFF34A853)
            CallDirection.OUTGOING -> Color(0xFF4285F4)
        }
    val timeText =
        if (item.timestampMs > 0L) {
            DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(item.timestampMs))
        } else {
            null
        }
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 74.dp)
                    .clickable(role = Role.Button, onClick = onClick)
                    .padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CarContactAvatar(
                displayName = displayTitle,
                size = 52.dp,
                ringColor = if (item.direction == CallDirection.MISSED) directionColor else null,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = displayTitle,
                    fontSize = 22.sp,
                    fontWeight = if (item.direction == CallDirection.MISSED) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (item.direction == CallDirection.MISSED) directionColor else palette.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = RoundedCornerShape(percent = 50),
                        color = directionColor.copy(alpha = if (palette.dark) 0.22f else 0.14f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            when (item.direction) {
                                CallDirection.MISSED ->
                                    IconCallMissed(modifier = Modifier.size(16.dp), tint = directionColor)
                                CallDirection.INCOMING ->
                                    IconCallReceived(modifier = Modifier.size(16.dp), tint = directionColor)
                                CallDirection.OUTGOING ->
                                    IconCallMade(modifier = Modifier.size(16.dp), tint = directionColor)
                            }
                            Text(
                                text = directionText,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = directionColor,
                                maxLines = 1,
                            )
                        }
                    }
                    if (item.name != null) {
                        Text(
                            text = formattedNumber,
                            fontSize = 16.sp,
                            color = palette.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    if (timeText != null) {
                        Text(text = timeText, fontSize = 16.sp, color = palette.secondaryText, maxLines = 1)
                    }
                }
            }
            Surface(shape = CircleShape, color = palette.cardSurfaceElevated, modifier = Modifier.size(48.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    IconCall(modifier = Modifier.size(22.dp), tint = palette.callAnswer)
                }
            }
        }
        if (showDivider) {
            HorizontalDivider(Modifier.padding(horizontal = 24.dp), thickness = 1.dp, color = palette.divider)
        }
    }
}

@Composable
internal fun PhoneCenteredMessage(
    text: String,
    modifier: Modifier = Modifier,
) {
    Box(modifier.padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text = text, fontSize = 22.sp, color = LocalCarPalette.current.secondaryText)
    }
}

private const val PHONE_TAB_INACTIVE_ALPHA = 0.56f
