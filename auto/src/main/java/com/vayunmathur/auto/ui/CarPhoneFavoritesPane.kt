package com.vayunmathur.auto.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import com.vayunmathur.library.ui.IconCall
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

/**
 * Responsive 3–4 column Coolwalk Favorites contact tile grid inside [CarPhoneScreen]:
 * elevated rounded contact cards with large colored monogram circles (`56dp`–`64dp`),
 * bold names, subtle call cue, and instant 1-tap calling.
 */
@Composable
fun CarPhoneFavoritesPane(
    directory: PhoneDirectorySnapshot,
    onPlaceCall: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val starred = directory.contacts.filter { it.starred }
    val favorites = starred.ifEmpty { directory.contacts.take(MAX_FALLBACK_FAVORITES) }
    when {
        !directory.hasContactsPermission ->
            PhoneCenteredMessage(stringResource(R.string.car_phone_permission_contacts), modifier)
        favorites.isEmpty() ->
            PhoneCenteredMessage(stringResource(R.string.car_phone_empty_favorites), modifier)
        else ->
            BoxWithConstraints(modifier.fillMaxSize()) {
                val columns = if (maxWidth >= WIDE_FAVORITES_BREAKPOINT) 4 else 3
                val avatarSize = if (columns == 4) 64.dp else 56.dp
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(favorites, key = { it.id }) { contact ->
                        FavoriteContactTile(
                            contact = contact,
                            avatarSize = avatarSize,
                            onClick = { onPlaceCall(contact.number) },
                        )
                    }
                }
            }
    }
}

@Composable
private fun FavoriteContactTile(
    contact: PhoneContactItem,
    avatarSize: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
) {
    val palette = LocalCarPalette.current
    Surface(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        color = palette.cardSurfaceElevated,
        border = BorderStroke(1.dp, palette.divider.copy(alpha = 0.6f)),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                CarContactAvatar(displayName = contact.name, size = avatarSize)
            }
            Text(
                text = contact.name,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconCall(modifier = Modifier.size(14.dp), tint = palette.callAnswer)
                Text(
                    text = contact.number,
                    fontSize = 13.sp,
                    color = palette.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private val WIDE_FAVORITES_BREAKPOINT = 760.dp
private const val MAX_FALLBACK_FAVORITES = 8
