package com.vayunmathur.travel.ui

/** Fixed JSON response bodies served by `TravelE2eFixtures.installFullTransport`. */
internal object TravelE2ePayloads {
    const val ONE_WAY_AS_OFFER =
        """{"offerId":"off_as_1","itineraryId":"itin_as_1","totalAmount":"250.00","currency":"USD",""" +
            """"owner":"Alaska Airlines","ownerIata":"AS","fareBrand":"Economy Classic","totalDurationMinutes":335,""" +
            """"passengerIds":["pax_1"],"passengers":[{"id":"pax_1","type":"adult"}],""" +
            """"conditions":{"refundBeforeDeparture":{"allowed":true,"penaltyAmount":"30.00",""" +
            """"penaltyCurrency":"USD"},""" +
            """"changeBeforeDeparture":{"allowed":true}},""" +
            """"refundPolicy":"Refundable with $30 fee","changePolicy":"Free changes before departure",""" +
            """"slices":[{"id":"sl_as_1","origin":"SFO","destination":"JFK","departureAt":"2027-06-15T08:00:00",""" +
            """"arrivalAt":"2027-06-15T16:35:00","durationMinutes":335,"stops":0,""" +
            """"segments":[{"id":"seg_as_1","carrier":"Alaska Airlines","carrierIata":"AS","flightNumber":"100",""" +
            """"origin":"SFO","destination":"JFK","departureAt":"2027-06-15T08:00:00",""" +
            """"arrivalAt":"2027-06-15T16:35:00",""" +
            """"aircraft":"Boeing 737","cabinClass":"economy","baggages":[{"type":"carry_on","quantity":1}]}]}]}"""

    const val ONE_WAY_BA_OFFER =
        """{"offerId":"off_ba_1","itineraryId":"itin_ba_1","totalAmount":"310.00","currency":"USD",""" +
            """"owner":"British Airways","ownerIata":"BA","fareBrand":"Economy Plus","totalDurationMinutes":480,""" +
            """"passengerIds":["pax_1"],"passengers":[{"id":"pax_1","type":"adult"}],""" +
            """"slices":[{"id":"sl_ba_1","origin":"SFO","destination":"JFK","departureAt":"2027-06-15T10:00:00",""" +
            """"arrivalAt":"2027-06-15T21:00:00","durationMinutes":480,"stops":1,""" +
            """"segments":[{"id":"seg_ba_1","carrier":"British Airways","carrierIata":"BA","flightNumber":"284",""" +
            """"origin":"SFO","destination":"JFK","departureAt":"2027-06-15T10:00:00","arrivalAt":"2027-06-15T21:00:00"}]}]}"""

    const val ONE_WAY_OFFERS =
        """{"offerRequestId":"req_ow_1","offers":[$ONE_WAY_AS_OFFER,$ONE_WAY_BA_OFFER]}"""

    private const val RT_SLICES =
        """[{"id":"sl_out_1","origin":"LHR","destination":"JFK","departureAt":"2027-06-15T09:00:00",""" +
            """"arrivalAt":"2027-06-15T12:00:00","durationMinutes":480,"stops":0,""" +
            """"segments":[{"id":"seg_out_1","carrier":"British Airways","carrierIata":"BA","flightNumber":"117",""" +
            """"origin":"LHR","destination":"JFK","departureAt":"2027-06-15T09:00:00",""" +
            """"arrivalAt":"2027-06-15T12:00:00"}]},""" +
            """{"id":"sl_in_1","origin":"JFK","destination":"LHR","departureAt":"2027-06-20T18:00:00",""" +
            """"arrivalAt":"2027-06-21T06:00:00","durationMinutes":420,"stops":0,""" +
            """"segments":[{"id":"seg_in_1","carrier":"British Airways","carrierIata":"BA","flightNumber":"118",""" +
            """"origin":"JFK","destination":"LHR","departureAt":"2027-06-20T18:00:00","arrivalAt":"2027-06-21T06:00:00"}]}]"""

    private const val RT_OFFER_BASIC =
        """{"offerId":"off_rt_basic","itineraryId":"itin_rt_1","totalAmount":"540.00","currency":"USD",""" +
            """"owner":"British Airways","ownerIata":"BA","fareBrand":"Economy Basic",""" +
            """"passengerIds":["pax_1"],"passengers":[{"id":"pax_1","type":"adult"}],"slices":$RT_SLICES}"""

    const val RT_OFFER_FLEX =
        """{"offerId":"off_rt_flex","itineraryId":"itin_rt_1","totalAmount":"620.00","currency":"USD",""" +
            """"owner":"British Airways","ownerIata":"BA","fareBrand":"Economy Flex",""" +
            """"refundPolicy":"Full refund before departure",""" +
            """"passengerIds":["pax_1"],"passengers":[{"id":"pax_1","type":"adult"}],"slices":$RT_SLICES}"""

    const val ROUND_TRIP_OFFERS =
        """{"offerRequestId":"req_rt_1","offers":[$RT_OFFER_BASIC,$RT_OFFER_FLEX]}"""

    const val ANCILLARIES =
        """{"status":"ready","seatMapsPending":false,"services":[""" +
            """{"id":"svc_bag_1","type":"baggage","title":"Checked bag 23kg","totalAmount":"35.00",""" +
            """"totalCurrency":"USD","maxQuantity":2,"passengerIds":["pax_1"]},""" +
            """{"id":"svc_prio_1","type":"priority_boarding","title":"Priority boarding","totalAmount":"18.00",""" +
            """"totalCurrency":"USD","maxQuantity":1,"passengerIds":["pax_1"]}],""" +
            """"seatMaps":[{"segmentId":"seg_as_1","cabinClass":"economy","deck":0,"aisles":1,""" +
            """"rows":[{"sections":[{"elements":[""" +
            """{"type":"seat","designator":"12A","available":true,"serviceId":"seat_12a",""" +
            """"totalAmount":"15.00","totalCurrency":"USD"},""" +
            """{"type":"seat","designator":"12B","available":false}]},""" +
            """{"elements":[{"type":"seat","designator":"12C","available":true,"serviceId":"seat_12c"}]}]}]}]}"""

    const val CHECKOUT_OK =
        """{"clientSecret":"pi_test_secret_1","publishableKey":"pk_test_123","quoteId":"q_e2e_1",""" +
            """"totalAmount":"318.00","currency":"USD","expiresAt":"2099-01-01T00:00:00Z","priceChanged":false}"""

    const val CHECKOUT_CHANGED =
        """{"clientSecret":"pi_test_secret_2","publishableKey":"pk_test_123","quoteId":"q_e2e_2",""" +
            """"totalAmount":"340.00","currency":"USD","expiresAt":"2099-01-01T00:00:00Z",""" +
            """"priceChanged":true,"originalAmount":"318.00"}"""

    const val ORDER_DETAIL =
        """{"orderId":"ord_flt_1","bookingReference":"REF884","totalAmount":"420.00","currency":"USD",""" +
            """"status":"confirmed","paymentStatus":"paid","passengerNames":["Alex Morgan"],""" +
            """"ticketNumbers":["125-9876543210"],"kind":"flight","canCancel":true,"canChange":true,""" +
            """"slices":[{"id":"sl_ord_1","origin":"LHR","destination":"JFK","departureAt":"2027-06-15T09:00:00",""" +
            """"arrivalAt":"2027-06-15T12:00:00","durationMinutes":480,"stops":0,""" +
            """"segments":[{"id":"seg_ord_1","carrier":"British Airways","carrierIata":"BA","flightNumber":"117",""" +
            """"origin":"LHR","destination":"JFK","departureAt":"2027-06-15T09:00:00","arrivalAt":"2027-06-15T12:00:00"}]}]}"""

    const val CANCEL_PREVIEW =
        """{"id":"can_quote_1","orderId":"ord_flt_1","refundAmount":"390.00","refundCurrency":"USD",""" +
            """"refundTo":"original payment","penaltyAmount":"30.00","commitable":true,"status":"pending"}"""

    const val CANCEL_CONFIRMED =
        """{"id":"can_quote_1","orderId":"ord_flt_1","refundAmount":"390.00","refundCurrency":"USD",""" +
            """"refundTo":"original payment","commitable":true,"status":"succeeded"}"""

    const val CHANGE_OFFERS =
        """{"id":"chg_req_1","offers":[{"id":"chg_off_1","changeTotalAmount":"45.00",""" +
            """"changeTotalCurrency":"USD","newTotalAmount":"465.00","newTotalCurrency":"USD",""" +
            """"description":"Same cabin next day","slices":[{"id":"sl_chg_1","origin":"LHR","destination":"JFK",""" +
            """"departureAt":"2027-06-16T09:00:00","arrivalAt":"2027-06-16T12:00:00"}]}]}"""

    const val CHANGE_PRICE =
        """{"outcome":"pay","amount":"45.00","currency":"USD","newFareAmount":"465.00"}"""

    const val STAY_RESULTS =
        """[{"id":"stay_res_1","name":"Hotel Lumiere Paris","rating":4,"reviewScore":9.1,""" +
            """"address":"12 Rue de Rivoli, Paris","amenities":["Wi-Fi","Breakfast","Gym"],""" +
            """"cheapestAmount":"185.00","cheapestCurrency":"USD"}]"""

    const val STAY_RATES =
        """{"name":"Hotel Lumiere Paris","rating":4,"reviewScore":9.1,"address":"12 Rue de Rivoli, Paris",""" +
            """"amenities":["Wi-Fi","Breakfast","Gym"],"description":"Boutique stay in central Paris.",""" +
            """"checkInTime":"15:00","checkOutTime":"11:00","rooms":[{"name":"Deluxe King","rates":[""" +
            """{"id":"rate_deluxe_1","boardType":"breakfast","totalAmount":"185.00","totalCurrency":"USD",""" +
            """"cancellation":"Free cancellation"}]}]}"""
}
