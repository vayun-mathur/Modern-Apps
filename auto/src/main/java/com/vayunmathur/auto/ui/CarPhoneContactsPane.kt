package com.vayunmathur.auto.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.domain.CarUiFormatters
import com.vayunmathur.auto.platform.PhoneContactItem
import com.vayunmathur.auto.platform.PhoneDirectorySnapshot
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconCall
import com.vayunmathur.library.ui.IconStar
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import kotlinx.coroutines.launch

/**
 * Contacts tab body inside [CarPhoneScreen]: spacious `68dp` Coolwalk rows with
 * colored monogram avatars, 1-tap call cue, and a fast A–Z quick-jump sidebar.
 */
@Composable
fun CarPhoneContactsPane(
    directory: PhoneDirectorySnapshot,
    onPlaceCall: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalCarPalette.current
    when {
        !directory.hasContactsPermission ->
            PhoneCenteredMessage(stringResource(R.string.car_phone_permission_contacts), modifier)
        directory.contacts.isEmpty() ->
            PhoneCenteredMessage(stringResource(R.string.car_phone_empty_contacts), modifier)
        else -> {
            val sortedContacts = remember(directory.contacts) { directory.contacts.sortedBy { it.name.lowercase() } }
            val indexMap =
                remember(sortedContacts) {
                    CarUiFormatters.buildAlphabetIndex(sortedContacts.map { it.name })
                }
            val listState = rememberLazyListState()
            val scope = rememberCoroutineScope()

            Row(modifier = modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    contentPadding = PaddingValues(bottom = 12.dp),
                ) {
                    itemsIndexed(sortedContacts, key = { _, contact -> contact.id }) { index, contact ->
                        ContactPhoneRow(
                            contact = contact,
                            showDivider = index < sortedContacts.lastIndex,
                            onClick = { onPlaceCall(contact.number) },
                            palette = palette,
                        )
                    }
                }
                if (indexMap.size >= 2) {
                    ContactsAlphabetSidebar(
                        letters = indexMap.keys.toList(),
                        onJump = { letter ->
                            indexMap[letter]?.let { idx -> scope.launch { listState.scrollToItem(idx) } }
                        },
                        palette = palette,
                    )
                }
            }
        }
    }
}

@Composable
private fun ContactsAlphabetSidebar(
    letters: List<Char>,
    onJump: (Char) -> Unit,
    palette: CarPalette,
) {
    Column(
        modifier =
            Modifier
                .fillMaxHeight()
                .width(56.dp)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        for (letter in letters) {
            Surface(
                onClick = { onJump(letter) },
                shape = RoundedCornerShape(10.dp),
                color = palette.cardSurfaceElevated,
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = letter.toString(),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.accent,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun ContactPhoneRow(
    contact: PhoneContactItem,
    showDivider: Boolean,
    onClick: () -> Unit,
    palette: CarPalette,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 68.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClick = onClick)
                    .padding(horizontal = 24.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CarContactAvatar(displayName = contact.name, size = 50.dp)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = contact.name,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (contact.starred) {
                        IconStar(modifier = Modifier.size(18.dp), tint = palette.accent)
                    }
                }
                Text(
                    text = CarUiFormatters.formatDialedNumber(contact.number),
                    fontSize = 17.sp,
                    color = palette.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Surface(shape = CircleShape, color = palette.cardSurfaceElevated, modifier = Modifier.size(48.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    IconCall(modifier = Modifier.size(22.dp), tint = palette.callAnswer)
                }
            }
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 24.dp),
                thickness = 1.dp,
                color = palette.divider,
            )
        }
    }
}
