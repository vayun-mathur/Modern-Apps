package com.vayunmathur.travel.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ElevatedCard
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconFlight
import com.vayunmathur.library.ui.IconHotel
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedCard
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.paneContentMargin
import com.vayunmathur.library.util.BottomNavBar
import com.vayunmathur.library.util.BottomNavBarItem
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.travel.R
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.data.BookedTrip
import com.vayunmathur.travel.data.RecentSearch
import com.vayunmathur.travel.network.PlaceDto
import com.vayunmathur.travel.network.StaySuggestionDto
import com.vayunmathur.travel.platform.HomeActions
import com.vayunmathur.travel.platform.TravelViewModel
import com.vayunmathur.library.ui.R as UiR

private val HOME_WIDE_MAX_WIDTH = 1120.dp

/**
 * Stateless home: the flights or stays search form (kept filled by the
 * hoisted form states) over recent searches and saved trips. Rendered from
 * literals by previews; the forms push the date/passenger dialog routes via
 * [backStack]. On expanded screens with recent searches or saved trips, the
 * search form sits beside the saved lists in a two-column layout.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    isStays: Boolean,
    flightForm: FlightFormState,
    stayForm: StayFormState,
    recents: List<RecentSearch>,
    trips: List<BookedTrip>,
    backStack: NavBackStack<Route>,
    autocomplete: suspend (String) -> List<PlaceDto>,
    staySuggestions: suspend (String) -> List<StaySuggestionDto>,
    actions: HomeActions,
) {
    val expanded = isExpandedWidth()
    val hasSecondary = recents.isNotEmpty() || trips.isNotEmpty()
    AppScaffold(
        title = stringResource(R.string.app_name),
        actions = {
            if (trips.isNotEmpty()) {
                TextButton(onClick = { actions.openTrips() }) { Text(stringResource(R.string.my_trips)) }
            }
            IconButton(onClick = { actions.openSettings() }) {
                IconSettings()
            }
        },
        bottomBar = {
            BottomNavBar {
                BottomNavBarItem(
                    selected = !isStays,
                    onClick = { actions.selectFlights() },
                    icon = { IconFlight() },
                    label = stringResource(R.string.flights),
                )
                BottomNavBarItem(
                    selected = isStays,
                    onClick = { actions.selectStays() },
                    icon = { IconHotel() },
                    label = stringResource(R.string.stays),
                )
            }
        },
    ) { padding ->
        if (expanded && hasSecondary) {
            Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.TopCenter,
            ) {
                Row(
                    modifier = Modifier
                        .widthIn(max = HOME_WIDE_MAX_WIDTH)
                        .fillMaxSize()
                        .padding(horizontal = paneContentMargin()),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    Column(
                        Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        HomeSearchSection(
                            isStays = isStays,
                            flightForm = flightForm,
                            stayForm = stayForm,
                            backStack = backStack,
                            autocomplete = autocomplete,
                            staySuggestions = staySuggestions,
                            actions = actions,
                        )
                    }
                    Column(
                        Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 8.dp),
                    ) {
                        HomeRecentsAndTripsSection(recents = recents, trips = trips, actions = actions)
                    }
                }
            }
        } else {
            DesktopMaxWidthContainer(Modifier.padding(padding)) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                ) {
                    HomeSearchSection(
                        isStays = isStays,
                        flightForm = flightForm,
                        stayForm = stayForm,
                        backStack = backStack,
                        autocomplete = autocomplete,
                        staySuggestions = staySuggestions,
                        actions = actions,
                    )
                    HomeRecentsAndTripsSection(recents = recents, trips = trips, actions = actions)
                    Column(Modifier.padding(bottom = 24.dp)) {}
                }
            }
        }
    }
}

@Composable
private fun HomeSearchSection(
    isStays: Boolean,
    flightForm: FlightFormState,
    stayForm: StayFormState,
    backStack: NavBackStack<Route>,
    autocomplete: suspend (String) -> List<PlaceDto>,
    staySuggestions: suspend (String) -> List<StaySuggestionDto>,
    actions: HomeActions,
) {
    if (!isStays) {
        FlightSearchForm(
            backStack = backStack,
            autocomplete = autocomplete,
            state = flightForm,
            onState = { actions.onFlightState(it) },
            onSearch = { query -> actions.searchFlights(query) },
        )
    } else {
        StaySearchForm(
            backStack = backStack,
            staySuggestions = staySuggestions,
            state = stayForm,
            onState = { actions.onStayState(it) },
            onSearch = { place, checkIn, checkOut, rooms, adults, lat, lng ->
                actions.searchStays(place, checkIn, checkOut, rooms, adults, lat, lng)
            },
        )
    }
}

@Composable
private fun HomeRecentsAndTripsSection(
    recents: List<RecentSearch>,
    trips: List<BookedTrip>,
    actions: HomeActions,
) {
    if (recents.isNotEmpty()) {
        Row(
            Modifier.fillMaxWidth().padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SectionHeader(stringResource(R.string.recent_searches), modifier = Modifier.weight(1f))
            TextButton(onClick = { actions.clearRecents() }) { Text(stringResource(UiR.string.clear)) }
        }
        recents.forEach { recent ->
            RecentSearchCard(recent) { actions.openRecent(recent) }
        }
    }

    if (trips.isNotEmpty()) {
        SectionHeader(stringResource(R.string.my_trips))
        trips.take(3).forEach { trip ->
            TripSummaryCard(trip) { actions.openTrip(trip) }
        }
        if (trips.size > 3) {
            TextButton(
                onClick = { actions.seeAllTrips() },
                modifier = Modifier.padding(horizontal = 8.dp),
            ) { Text(pluralStringResource(R.plurals.see_all_trips, trips.size, trips.size)) }
        }
    }
}

@Composable
private fun RecentSearchCard(recent: RecentSearch, onClick: () -> Unit) {
    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {},
    ) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            IconFlight()
            Text(
                recent.label,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun TripSummaryCard(trip: BookedTrip, onClick: () -> Unit) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {},
    ) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    trip.route,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${TravelViewModel.prettyDate(trip.departDate)} · ${trip.bookingReference}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                formatMoney(trip.amount, trip.currency),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
