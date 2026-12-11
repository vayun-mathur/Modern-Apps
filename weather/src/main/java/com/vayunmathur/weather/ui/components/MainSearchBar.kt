package com.vayunmathur.weather.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DrawerState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconMenu
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.weather.R
import com.vayunmathur.weather.data.SavedLocation
import kotlinx.coroutines.launch

/**
 * 56 dp `CircleShape` pill `Surface` with a hamburger icon on the left and
 * the active location name centered. The whole surface is also clickable
 * to toggle the drawer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainSearchBar(
    paddingValues: PaddingValues,
    drawerState: DrawerState,
    activeLocation: SavedLocation?,
    /**
     * False where there is no modal drawer to toggle — the expanded
     * layout, where the locations list is already a permanent panel beside
     * the forecast. The bar then renders as a plain location label: no
     * hamburger button, and the surface is not clickable, so it cannot arm
     * a drawer state (and the back handler keyed off it) that nothing
     * on screen can satisfy.
     */
    drawerToggleEnabled: Boolean = true,
    placeholderText: String = "••••",
) {
    val scope = rememberCoroutineScope()
    val toggleDrawer = {
        scope.launch {
            drawerState.apply { if (isClosed) open() else close() }
        }
        Unit
    }
    val locationText =
        activeLocation?.let { loc ->
            buildString {
                append(loc.name)
                if (loc.country.isNotBlank()) {
                    append(", ")
                    append(loc.country)
                }
            }
        } ?: placeholderText

    val locationsActionLabel = stringResource(R.string.locations)

    Surface(
        color = getSearchBarColor(),
        shape = CircleShape,
        shadowElevation = 1.dp,
        modifier =
            Modifier
                .padding(
                    top = paddingValues.calculateTopPadding() + 8.dp,
                    start = 16.dp,
                    end = 16.dp,
                ).fillMaxWidth()
                .then(
                    if (drawerToggleEnabled) {
                        Modifier.clickable(
                            onClickLabel = locationsActionLabel,
                            role = Role.Button,
                        ) { toggleDrawer() }
                    } else {
                        Modifier
                    },
                ),
    ) {
        Row(
            modifier =
                Modifier
                    .height(56.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (drawerToggleEnabled) {
                IconButton(onClick = { toggleDrawer() }) {
                    IconMenu(tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(4.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = locationText,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (activeLocation?.isCurrent == true) {
                    Text(
                        text = stringResource(R.string.current_location),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
        }
    }
}

@Composable
private fun getSearchBarColor() = MaterialTheme.colorScheme.surface.copy(alpha = 0.4f)
