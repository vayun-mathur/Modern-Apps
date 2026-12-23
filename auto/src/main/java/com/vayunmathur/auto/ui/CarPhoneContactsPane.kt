package com.vayunmathur.auto.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.PhoneContactItem
import com.vayunmathur.auto.platform.PhoneDirectorySnapshot
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconCall
import com.vayunmathur.library.ui.IconStar
import com.vayunmathur.library.ui.Text

/** Contacts tab body inside [CarPhoneScreen]: flat Coolwalk rows with hairline dividers. */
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
        else ->
            LazyColumn(
                modifier = modifier,
                contentPadding = PaddingValues(bottom = 12.dp),
            ) {
                itemsIndexed(directory.contacts, key = { _, contact -> contact.id }) { index, contact ->
                    ContactPhoneRow(
                        contact = contact,
                        showDivider = index < directory.contacts.lastIndex,
                        onClick = { onPlaceCall(contact.number) },
                        palette = palette,
                    )
                }
            }
    }
}

/** Favorites 4-column circular-avatar grid matching `07_phone.png`. */
@Composable
internal fun PhoneFavoritesBody(
    directory: PhoneDirectorySnapshot,
    onPlaceCall: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalCarPalette.current
    val starred = directory.contacts.filter { it.starred }
    val favorites = starred.ifEmpty { directory.contacts.take(MAX_FALLBACK_FAVORITES) }
    when {
        !directory.hasContactsPermission ->
            PhoneCenteredMessage(stringResource(R.string.car_phone_permission_contacts), modifier)
        favorites.isEmpty() ->
            PhoneCenteredMessage(stringResource(R.string.car_phone_empty_favorites), modifier)
        else ->
            LazyVerticalGrid(
                columns = GridCells.Fixed(FAVORITES_COLUMNS),
                modifier = modifier,
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                items(favorites, key = { it.id }) { contact ->
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable(role = Role.Button, onClick = { onPlaceCall(contact.number) })
                                .padding(horizontal = 4.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        PhoneContactAvatar(label = contact.name, size = 84.dp)
                        Text(
                            text = contact.name,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Normal,
                            color = palette.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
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
                    .heightIn(min = 76.dp)
                    .clickable(role = Role.Button, onClick = onClick)
                    .padding(horizontal = 24.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PhoneContactAvatar(label = contact.name, size = 52.dp)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = contact.name,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Normal,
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
                    text = contact.number,
                    fontSize = 18.sp,
                    color = palette.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconCall(modifier = Modifier.size(26.dp), tint = palette.primaryText)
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

private const val FAVORITES_COLUMNS = 4
private const val MAX_FALLBACK_FAVORITES = 8
