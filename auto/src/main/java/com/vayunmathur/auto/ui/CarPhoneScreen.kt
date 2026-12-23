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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.CallDirection
import com.vayunmathur.auto.platform.PhoneDirectorySnapshot
import com.vayunmathur.auto.platform.RecentCallItem
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconCall
import com.vayunmathur.library.ui.IconContacts
import com.vayunmathur.library.ui.IconDialpad
import com.vayunmathur.library.ui.IconHistory
import com.vayunmathur.library.ui.IconPerson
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
 * Built-in Coolwalk Phone / Dialer screen (`Route.Phone`, matching `07_phone.png`):
 * Material top tab header with Phone badge and 4 icon-over-label tabs (**Favorites**,
 * **Recents**, **Contacts**, **Dialpad**), circular contact avatars, and car dialpad.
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
            val bodyMod = Modifier.weight(1f).fillMaxWidth()
            when (activeTab) {
                CarPhoneTab.FAVORITES -> PhoneFavoritesBody(directory, onPlaceCall, bodyMod)
                CarPhoneTab.RECENTS -> PhoneRecentsBody(directory, onPlaceCall, bodyMod)
                CarPhoneTab.CONTACTS -> CarPhoneContactsPane(directory, onPlaceCall, bodyMod)
                CarPhoneTab.DIALPAD -> CarPhoneDialpadPane(onPlaceCall, bodyMod)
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
        modifier = Modifier.fillMaxWidth().height(88.dp).padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(shape = CircleShape, color = Color.White, modifier = Modifier.size(44.dp)) {
            Box(contentAlignment = Alignment.Center) {
                IconCall(modifier = Modifier.size(24.dp), tint = Color(0xFF202124))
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
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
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
    val displayTitle = item.name?.takeIf { it.isNotBlank() } ?: item.number
    val directionText =
        when (item.direction) {
            CallDirection.INCOMING -> stringResource(R.string.car_phone_call_incoming)
            CallDirection.OUTGOING -> stringResource(R.string.car_phone_call_outgoing)
            CallDirection.MISSED -> stringResource(R.string.car_phone_call_missed)
        }
    val timeText =
        if (item.timestampMs >
            0L
        ) {
            DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(item.timestampMs))
        } else {
            null
        }
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 76.dp)
                    .clickable(role = Role.Button, onClick = onClick)
                    .padding(horizontal = 24.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PhoneContactAvatar(label = displayTitle, size = 52.dp)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = displayTitle,
                    fontSize = 23.sp,
                    color = if (item.direction == CallDirection.MISSED) palette.callEnd else palette.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = directionText,
                        fontSize = 18.sp,
                        color = if (item.direction == CallDirection.MISSED) palette.callEnd else palette.secondaryText,
                        maxLines = 1,
                    )
                    if (item.name != null) {
                        Text(
                            text = item.number,
                            fontSize = 18.sp,
                            color = palette.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    if (timeText != null) {
                        Text(text = timeText, fontSize = 17.sp, color = palette.secondaryText, maxLines = 1)
                    }
                }
            }
            IconCall(modifier = Modifier.size(26.dp), tint = palette.primaryText)
        }
        if (showDivider) {
            HorizontalDivider(Modifier.padding(horizontal = 24.dp), thickness = 1.dp, color = palette.divider)
        }
    }
}

@Composable
internal fun PhoneContactAvatar(
    label: String,
    size: Dp = 52.dp,
) {
    val bg = AVATAR_COLORS[(label.hashCode() and Int.MAX_VALUE) % AVATAR_COLORS.size]
    Surface(shape = CircleShape, color = bg, modifier = Modifier.size(size)) {
        Box(contentAlignment = Alignment.Center) {
            val initial = label.firstOrNull { it.isLetter() }?.uppercaseChar()
            if (initial != null) {
                Text(text = initial.toString(), fontSize = if (size >= 76.dp) 34.sp else 22.sp, color = Color.White)
            } else {
                IconPerson(modifier = Modifier.size(size * 0.5f), tint = Color.White)
            }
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
private val AVATAR_COLORS =
    listOf(
        Color(0xFF0277BD),
        Color(0xFFD84315),
        Color(0xFF454746),
        Color(0xFF00695C),
        Color(0xFF7B1FA2),
        Color(0xFF2E7D32),
    )
