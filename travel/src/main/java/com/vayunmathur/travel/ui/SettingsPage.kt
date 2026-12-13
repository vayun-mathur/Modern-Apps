package com.vayunmathur.travel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.platform.SettingsActions
import com.vayunmathur.travel.platform.TravelViewModel
import com.vayunmathur.travel.platform.createCustomer
import com.vayunmathur.travel.platform.loadAirlines
import com.vayunmathur.travel.platform.removeCustomer
import com.vayunmathur.travel.platform.removeFrequentFlyer
import com.vayunmathur.travel.platform.saveFrequentFlyer

/** Binds [TravelViewModel] and the back stack to the stateless [SettingsScreen]. */
@Composable
fun SettingsPage(backStack: NavBackStack<Route>, viewModel: TravelViewModel) {
    val frequentFlyers by viewModel.frequentFlyers.collectAsStateWithLifecycle()
    val hasLoadedFrequentFlyers by viewModel.hasLoadedFrequentFlyers.collectAsStateWithLifecycle()
    val airlines by viewModel.airlines.collectAsStateWithLifecycle()
    val customers by viewModel.customers.collectAsStateWithLifecycle()
    val hasLoadedCustomers by viewModel.hasLoadedCustomers.collectAsStateWithLifecycle()
    val customerError by viewModel.customerError.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { viewModel.loadAirlines() }

    val actions = remember(viewModel, backStack) {
        object : SettingsActions {
            override fun removeFrequentFlyer(airlineIata: String) = viewModel.removeFrequentFlyer(airlineIata)
            override fun saveFrequentFlyer(iata: String, number: String, name: String) =
                viewModel.saveFrequentFlyer(iata, number, name)

            override fun removeCustomer(id: String) = viewModel.removeCustomer(id)
            override fun createCustomer(email: String, given: String, family: String, phone: String) =
                viewModel.createCustomer(email, given, family, phone)

            override fun back() = backStack.pop()
        }
    }
    SettingsScreen(
        frequentFlyers = frequentFlyers,
        airlines = airlines,
        customers = customers,
        customerError = customerError,
        actions = actions,
        hasLoadedFrequentFlyers = hasLoadedFrequentFlyers,
        hasLoadedCustomers = hasLoadedCustomers,
    )
}
