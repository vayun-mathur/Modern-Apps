package com.vayunmathur.taxi

import com.vayunmathur.taxi.data.LatLng
import com.vayunmathur.taxi.data.Place
import com.vayunmathur.taxi.data.lyft.PendingRideOffer
import com.vayunmathur.taxi.network.lyft.LyftToken

/**
 * Deterministic constants and JSON fixtures for `:taxi` instrumented E2E tests.
 * Every timestamp, coordinate, identifier, and price is a fixed constant.
 */
internal object TaxiE2eFixtures {
    const val RIDE_TAB = "Ride"
    const val CURRENT_RIDE_TAB = "Current ride"
    const val SETTINGS_TAB = "Settings"
    const val GATE_TITLE = "Grant Required Permissions"

    const val PICKUP_LABEL = "Pickup"
    const val DESTINATION_LABEL = "Destination"
    const val USE_CURRENT_LOCATION_DESC = "Use current location"
    const val CLEAR_DESTINATION_DESC = "Clear destination"
    const val ENTER_DESTINATION = "Enter a destination to see fares"
    const val COMPARING_FARES = "Comparing fares…"
    const val CHOOSE_RIDE = "Choose a ride"
    const val BEST_PRICE = "Best price"
    const val SIGN_IN_LYFT_FARES = "Sign in to Lyft to see fares"
    const val BOOK_WITH_LYFT = "Book with Lyft"

    const val LYFT_PROVIDER = "Lyft"
    const val SIGNED_IN = "Signed in"
    const val NOT_SIGNED_IN = "Not signed in"
    const val SIGN_OUT = "Sign out"
    const val SIGN_OUT_TITLE = "Sign out of Lyft?"
    const val SIGN_OUT_MESSAGE = "Revokes your Lyft session on this device."
    const val PAYMENT_METHODS = "Payment methods"
    const val PAYMENT_SIGN_IN = "Sign in to Lyft to manage payments"
    const val PAYMENT_NONE = "No payment methods"
    const val PAYMENT_DEFAULT = "Default"
    const val ADD_CARD = "Add card"
    const val ADD_CARD_TITLE = "Add a card"
    const val SET_AS_DEFAULT = "Set as default"
    const val REMOVE = "Remove"
    const val RETRY = "Retry"
    const val ADD = "Add"
    const val CANCEL = "Cancel"
    const val CLOSE = "Close"
    const val CONTINUE = "Continue"
    const val BOOK = "Book"
    const val DONE = "Done"
    const val CALL = "Call"

    const val PHONE_LABEL = "Phone number"
    const val SEND_CODE = "Send code"
    const val VERIFICATION_CODE = "Verification code"
    const val VERIFY = "Verify"
    const val ACCOUNT_EMAIL = "Account email"

    const val CHOOSE_PAYMENT = "Choose payment"
    const val CONFIRM_BOOKING = "Confirm booking"
    const val NO_CURRENT_RIDE = "No ride in progress"
    const val TRACK_RIDE = "Track ride"
    const val CANCEL_RIDE = "Cancel ride"
    const val CANCEL_RIDE_TITLE = "Cancel ride?"
    const val CANCEL_RIDE_MESSAGE = "Cancelling may incur a fee."
    const val KEEP_RIDE = "Keep ride"
    const val RIDE_CANCELLED = "Ride cancelled"

    const val STATUS_FINDING = "Finding a driver"
    const val STATUS_EN_ROUTE = "Driver on the way"
    const val STATUS_ARRIVED = "Driver arrived"
    const val STATUS_ON_TRIP = "Heading to destination"
    const val RIDE_COMPLETE = "Ride complete"
    const val RIDE_ENDED = "Ride ended"

    const val CARD_INVALID_NUMBER = "Invalid card number"
    const val CARD_INVALID_EXPIRY = "Use MM/YY expiry"
    const val CARD_EXPIRED = "Card expired"
    const val CARD_INVALID_CVC = "Invalid CVC"

    const val FIXED_SAVED_AT_MS = 1_767_225_600_000L
    const val FIXED_EXPIRED_TOKEN_MS = 1_577_836_800_000L
    const val FIXED_FUTURE_TOKEN_MS = 4_102_444_800_000L

    val GPS_LOCATION = LatLng(37.7749, -122.4194)
    val PICKUP_GPS = Place("123 Market St", "123 Market St, San Francisco, CA", GPS_LOCATION)
    val PICKUP_HOME = Place("Ferry Building", "1 Ferry Building, San Francisco, CA", LatLng(37.7955, -122.3937))
    val DROPOFF_WORK = Place("Central Park Plaza", "500 Howard St, San Francisco, CA", LatLng(37.7879, -122.3965))
    val DROPOFF_AIRPORT = Place("SFO Terminal 1", "San Francisco International Airport", LatLng(37.6213, -122.3790))

    val TEST_LYFT_TOKEN =
        LyftToken(
            accessToken = "e2e-lyft-access-token",
            tokenType = "Bearer",
            refreshToken = "e2e-lyft-refresh-token",
            expiresIn = 86_400L,
            scope = "rides",
            userId = "rider-42",
        )

    const val TWO_ACCOUNTS_JSON =
        """{"chargeAccounts":[""" +
            """{"id":"ca-visa-1","label":"Visa ••1111","default":true},""" +
            """{"id":"ca-mc-2","kind":"Mastercard","lastFour":"2222","default":false}""" +
            """]}"""

    const val MC_DEFAULT_ACCOUNTS_JSON =
        """{"chargeAccounts":[""" +
            """{"id":"ca-visa-1","label":"Visa ••1111","default":false},""" +
            """{"id":"ca-mc-2","kind":"Mastercard","lastFour":"2222","default":true}""" +
            """]}"""

    const val SINGLE_MC_ACCOUNT_JSON =
        """{"chargeAccounts":[""" +
            """{"id":"ca-mc-2","kind":"Mastercard","lastFour":"2222","default":true}""" +
            """]}"""

    const val ADDED_AMEX_ACCOUNTS_JSON =
        """{"chargeAccounts":[""" +
            """{"id":"ca-amex-3","label":"Amex ••4242","default":true},""" +
            """{"id":"ca-visa-1","label":"Visa ••1111","default":false}""" +
            """]}"""

    const val EMPTY_ACCOUNTS_JSON = """{"chargeAccounts":[]}"""

    const val STRIPE_STRATEGY_JSON =
        """{"strategies":[{"stripe_card_data":{"api_key":"pk_test_e2e_only"}}]}"""

    const val STRIPE_TOKEN_JSON = """{"id":"tok_e2e_stubbed"}"""

    const val CREATED_RIDE_JSON = """{"trip_details":{"trip_id":"ride-888"}}"""

    const val DRIVER_LOCATION_JSON =
        """{"location":{"lat":37.7810,"lng":-122.4050,"bearing":90.0}}"""

    const val MULTI_OFFERS_JSON =
        """{"offers":{""" +
            """"purchase_session_id":"ps-e2e-1","offers_response_id":"or-e2e-1","offers_list":[""" +
            """{"id":"offer-xl","offer_product_id":"lyft_plus","offer_token":"ot-xl",""" +
            """"cost_estimate":{"ride_type":"lyft_plus","upfront_cost_cents":2450,""" +
            """"currency":"USD","primetime_multiplier":1.5,"cost_token":"ct-xl",""" +
            """"estimated_duration_seconds":1200},""" +
            """"ride_type_details":{"seats":6,"display_properties":{"name":"Lyft XL"}},""" +
            """"ride_travel_details":{"pickup_estimate":{"duration_range":{"duration_ms":360000}}}},""" +
            """{"id":"offer-std","offer_product_id":"lyft","offer_token":"ot-std",""" +
            """"cost_estimate":{"ride_type":"lyft","upfront_cost_cents":1400,""" +
            """"currency":"USD","cost_token":"ct-std","estimated_duration_seconds":900,""" +
            """"applicable_coupons":[{"discount_amount_min":300,"discount_amount_max":300}]},""" +
            """"ride_type_details":{"seats":4,"display_properties":{"name":"Lyft Standard"}},""" +
            """"ride_travel_details":{"pickup_estimate":{"duration_range":{"duration_ms":240000}}}},""" +
            """{"id":"offer-prio","offer_product_id":"lyft_prio","offer_token":"ot-prio",""" +
            """"cost_estimate":{"ride_type":"lyft_prio","estimated_cost_cents_min":1600,""" +
            """"estimated_cost_cents_max":1900,"currency":"USD","cost_token":"ct-prio",""" +
            """"estimated_duration_seconds":840},""" +
            """"ride_type_details":{"seats":4,"display_properties":{"name":"Priority Pickup"}},""" +
            """"ride_travel_details":{"pickup_estimate":{"duration_range":{"duration_ms":120000}}}}""" +
            """]}}"""

    fun activeRideJson(
        rideId: String = "ride-e2e-1",
        status: String = "approaching",
        etaSeconds: Int = 300,
    ): String =
        """{"ride":{"ride_id":"$rideId","status":"$status",""" +
            """"driver":{"first_name":"Jo","last_name":"Smith","phone_number":"+15550199","rating":4.9},""" +
            """"vehicle":{"make":"Toyota","model":"Camry","color":"Black","license_plate":"XYZ123"},""" +
            """"location":{"lat":37.7810,"lng":-122.4050,"bearing":90.0},""" +
            """"stops":[""" +
            """{"location":{"lat":37.7955,"lng":-122.3937,"place_name":"Ferry Building"},""" +
            """"kind":"pickup","completed":false,"eta_seconds":$etaSeconds},""" +
            """{"location":{"lat":37.7879,"lng":-122.3965,"place_name":"Central Park Plaza"},""" +
            """"kind":"dropoff","completed":false,"eta_seconds":900}""" +
            """]}}"""

    fun pendingRideOffer(expiryMs: Long?): PendingRideOffer =
        PendingRideOffer(
            offerId = "offer-pending-1",
            offerToken = "ot-pending-1",
            costToken = "ct-pending-1",
            rideType = "lyft",
            costTokenExpiryMs = expiryMs,
            productId = "lyft",
            displayName = "Lyft Standard",
            fareLowMinor = 1100,
            fareHighMinor = 1100,
            currency = "USD",
            pickupEtaMinutes = 4,
            tripDurationMinutes = 15,
            pickupName = PICKUP_HOME.name,
            pickupAddress = PICKUP_HOME.address,
            pickupLat = PICKUP_HOME.location.latitude,
            pickupLng = PICKUP_HOME.location.longitude,
            dropoffName = DROPOFF_WORK.name,
            dropoffAddress = DROPOFF_WORK.address,
            dropoffLat = DROPOFF_WORK.location.latitude,
            dropoffLng = DROPOFF_WORK.location.longitude,
            chargeAccountId = "ca-visa-1",
            purchaseSessionId = "ps-e2e-1",
            savedAtMs = FIXED_SAVED_AT_MS,
        )
}
