package com.vayunmathur.library.carhost

import android.graphics.Bitmap
import android.net.Uri
import android.text.SpannableString
import android.text.Spanned
import androidx.car.app.dialer.TelephoneKeypadTemplate
import androidx.car.app.messaging.model.CarMessage
import androidx.car.app.messaging.model.ConversationCallback
import androidx.car.app.messaging.model.ConversationItem
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.CarText
import androidx.car.app.model.DateTimeWithZone
import androidx.car.app.model.Distance
import androidx.car.app.model.DurationSpan
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.InputCallback
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.ParkedOnlyOnClickListener
import androidx.car.app.model.Row
import androidx.car.app.model.RowSection
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.SectionedItemList
import androidx.car.app.model.SectionedItemTemplate
import androidx.car.app.model.Tab
import androidx.car.app.model.TabContents
import androidx.car.app.model.TabTemplate
import androidx.car.app.model.Template
import androidx.car.app.model.TemplateWrapper
import androidx.car.app.model.signin.InputSignInMethod
import androidx.car.app.model.signin.PinSignInMethod
import androidx.car.app.model.signin.ProviderSignInMethod
import androidx.car.app.model.signin.QRCodeSignInMethod
import androidx.car.app.model.signin.SignInTemplate
import androidx.car.app.navigation.model.Lane
import androidx.car.app.navigation.model.LaneDirection
import androidx.car.app.navigation.model.MapTemplate
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.PlaceListNavigationTemplate
import androidx.car.app.navigation.model.RoutePreviewNavigationTemplate
import androidx.car.app.navigation.model.RoutingInfo
import androidx.car.app.navigation.model.Step
import androidx.car.app.navigation.model.TravelEstimate
import androidx.core.app.Person
import androidx.core.graphics.drawable.IconCompat
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class HostTemplateExtendedParsersTest {
    private fun row(
        title: String,
        text: String? = null,
        browse: Boolean = false,
    ): Row {
        val b = Row.Builder().setTitle(title).setBrowsable(browse)
        if (text != null) b.addText(text)
        if (browse) b.setOnClickListener {}
        return b.build()
    }

    private fun action(title: String): Action =
        Action
            .Builder()
            .setTitle(title)
            .setOnClickListener {}
            .build()

    private fun itemList(vararg rows: Row): ItemList =
        ItemList.Builder().also { b -> rows.forEach { b.addItem(it) } }.build()

    @Test fun unknownTemplateFallsBackToPane() {
        val fake = object : Template {}
        val parsed = HostTemplateParsers.parse(TemplateWrapper.wrap(fake))
        assertTrue(parsed is HostTemplate.Pane)
    }

    @Test fun navigationDistanceUnitsEstimateAndAllLaneShapes() {
        assertEquals("2.5 km", navWith(Distance.create(2.5, Distance.UNIT_KILOMETERS), 300).distanceText)
        assertEquals("5 min", navWith(Distance.create(2.5, Distance.UNIT_KILOMETERS), 300).etaText)
        assertEquals("1.5 mi", navWith(Distance.create(1.5, Distance.UNIT_MILES_P1), 5400).distanceText)
        assertEquals("1 h 30 min", navWith(Distance.create(1.5, Distance.UNIT_MILES_P1), 5400).etaText)
        assertEquals("300 ft", navWith(Distance.create(300.0, Distance.UNIT_FEET), null).distanceText)
        assertEquals("7 m", navWith(Distance.create(7.0, Distance.UNIT_YARDS), null).distanceText)
        assertNull(navWith(Distance.create(7.0, Distance.UNIT_METERS), 0).etaText)
        assertNull(navWith(Distance.create(7.0, Distance.UNIT_METERS), Long.MAX_VALUE).etaText)
        val all = navWith(Distance.create(1.0, Distance.UNIT_KILOMETERS_P1), null)
        for (arrow in listOf("↑", "⬉", "⬊", "←", "→", "↰", "↱", "↩", "↪", "•")) {
            assertTrue(all.lanesText!!.contains(arrow), arrow)
        }
    }

    private fun navWith(
        distance: Distance,
        estimateSeconds: Long?,
    ): HostTemplate.Navigation {
        val shapes =
            listOf(
                LaneDirection.SHAPE_STRAIGHT,
                LaneDirection.SHAPE_SLIGHT_LEFT,
                LaneDirection.SHAPE_SLIGHT_RIGHT,
                LaneDirection.SHAPE_NORMAL_LEFT,
                LaneDirection.SHAPE_NORMAL_RIGHT,
                LaneDirection.SHAPE_SHARP_LEFT,
                LaneDirection.SHAPE_SHARP_RIGHT,
                LaneDirection.SHAPE_U_TURN_LEFT,
                LaneDirection.SHAPE_U_TURN_RIGHT,
                LaneDirection.SHAPE_UNKNOWN,
            )
        var stepB =
            Step
                .Builder()
                .setCue("Go")
                .setRoad("Rd")
                .setLanesImage(CarIcon.APP_ICON)
        shapes.forEach { s ->
            stepB = stepB.addLane(Lane.Builder().addDirection(LaneDirection.create(s, true)).build())
        }
        val routing =
            RoutingInfo
                .Builder()
                .setCurrentStep(stepB.build(), distance)
                .setLoading(false)
                .build()
        val b =
            NavigationTemplate
                .Builder()
                .setNavigationInfo(routing)
                .setActionStrip(ActionStrip.Builder().addAction(action("E")).build())
        if (estimateSeconds != null) {
            val arrival = DateTimeWithZone.create(ZonedDateTime.parse("2026-01-17T12:00:00Z"))
            b.setDestinationTravelEstimate(
                TravelEstimate.Builder(distance, arrival).setRemainingTimeSeconds(estimateSeconds).build(),
            )
        }
        return HostTemplateParsers.parseNavigation(b.build())
    }

    @Test fun tabContentsInnerVariantsParse() {
        val grid =
            GridTemplate
                .Builder()
                .setTitle("G")
                .setSingleList(
                    ItemList
                        .Builder()
                        .addItem(
                            GridItem
                                .Builder()
                                .setTitle("GI")
                                .setImage(CarIcon.APP_ICON)
                                .setOnClickListener {}
                                .build(),
                        ).build(),
                ).build()
        assertTrue(tabWith(grid).content is HostTemplate.Grid)
        val search =
            SearchTemplate
                .Builder(object : SearchTemplate.SearchCallback {})
                .setItemList(itemList(row("SR")))
                .build()
        assertTrue(tabWith(search).content is HostTemplate.Search)
        val navStep = Step.Builder().setCue("C").build()
        val nav =
            NavigationTemplate
                .Builder()
                .setNavigationInfo(
                    RoutingInfo.Builder().setCurrentStep(navStep, Distance.create(1.0, Distance.UNIT_METERS)).build(),
                ).setActionStrip(ActionStrip.Builder().addAction(action("E")).build())
                .build()
        assertTrue(tabWith(nav).content is HostTemplate.Navigation)
    }

    private fun tabWith(inner: Template): HostTemplate.Tabs {
        val callback =
            object : TabTemplate.TabCallback {
                override fun onTabSelected(tabContentId: String) {}
            }
        val template =
            TabTemplate
                .Builder(callback)
                .setHeaderAction(Action.APP_ICON)
                .addTab(
                    Tab
                        .Builder()
                        .setTitle("T")
                        .setContentId("a")
                        .setIcon(CarIcon.APP_ICON)
                        .build(),
                ).addTab(
                    Tab
                        .Builder()
                        .setTitle("U")
                        .setContentId("b")
                        .setIcon(CarIcon.APP_ICON)
                        .build(),
                ).setActiveTabContentId("a")
                .setTabContents(TabContents.Builder(inner).build())
                .build()
        return HostTemplateParsers.parse(TemplateWrapper.wrap(template)) as HostTemplate.Tabs
    }

    @Test fun legacyMapPaneAndListParse() {
        val withPane = MapTemplate.Builder().setPane(Pane.Builder().addRow(row("MapRow")).build()).build()
        assertTrue(HostTemplateParsers.parse(TemplateWrapper.wrap(withPane)) is HostTemplate.Pane)
        val withList = MapTemplate.Builder().setItemList(itemList(row("MapListRow"))).build()
        assertTrue(HostTemplateParsers.parse(TemplateWrapper.wrap(withList)) is HostTemplate.Pane)
    }

    @Test fun rowsAndGridItemsWithImagesAndLoading() {
        val icon =
            CarIcon.createOriginalIcon(
                IconCompat.createWithBitmap(Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)),
            )
        val imgRow =
            Row
                .Builder()
                .setTitle("ImgRow")
                .setImage(icon)
                .setOnClickListener {}
                .setBrowsable(true)
                .build()
        val template =
            ListTemplate
                .Builder()
                .setTitle("I")
                .setSingleList(itemList(imgRow))
                .build()
        val parsed = HostTemplateParsers.parse(TemplateWrapper.wrap(template)) as HostTemplate.TemplateList
        assertNotNull(
            parsed.sections
                .single()
                .rows
                .single()
                .image,
        )
        val loadingItem =
            GridItem
                .Builder()
                .setTitle("LoadItem")
                .setLoading(true)
                .build()
        val grid = GridTemplate.Builder().setSingleList(ItemList.Builder().addItem(loadingItem).build()).build()
        assertTrue((HostTemplateParsers.parse(TemplateWrapper.wrap(grid)) as HostTemplate.Grid).items.single().loading)
        val pane = PaneTemplate.Builder(Pane.Builder().setLoading(true).build()).build()
        assertTrue((HostTemplateParsers.parse(TemplateWrapper.wrap(pane)) as HostTemplate.Pane).loading)
    }

    @Test fun sectionFallbackTabLoadingBlankRowAndKeypadDefaults() {
        val secTemplate =
            SectionedItemTemplate
                .Builder()
                .addSection(
                    RowSection.Builder().addItem(row("NoTitleRow")).build(),
                ).build()
        val secParsed = HostTemplateParsers.parse(TemplateWrapper.wrap(secTemplate)) as HostTemplate.TemplateList
        assertNull(secParsed.sections.single().header)

        val blank =
            Row
                .Builder()
                .setTitle(" ")
                .setOnClickListener {}
                .setBrowsable(true)
                .build()
        val blankParsed =
            HostTemplateParsers.parse(
                TemplateWrapper.wrap(ListTemplate.Builder().setSingleList(itemList(blank)).build()),
            )
        assertTrue(
            (blankParsed as HostTemplate.TemplateList)
                .sections
                .single()
                .rows
                .isEmpty(),
        )

        val keypad =
            TelephoneKeypadTemplate
                .Builder(
                    Action
                        .Builder()
                        .setIcon(CarIcon.APP_ICON)
                        .setOnClickListener {
                        }.build(),
                ) {}
                .build()
        val kp = HostTemplateParsers.parse(TemplateWrapper.wrap(keypad)) as HostTemplate.Keypad
        assertEquals("", kp.phoneNumber)
        assertNull(kp.title)

        val emptySection =
            SectionedItemTemplate
                .Builder()
                .addSection(
                    RowSection.Builder().setTitle("EmptySec").build(),
                ).build()
        assertTrue(
            (
                HostTemplateParsers.parse(
                    TemplateWrapper.wrap(emptySection),
                ) as HostTemplate.TemplateList
            ).sections.single().rows.isEmpty(),
        )
        val msg = MessageTemplate.Builder("M").setLoading(true).build()
        assertTrue((HostTemplateParsers.parse(TemplateWrapper.wrap(msg)) as HostTemplate.Message).loading)
    }

    private fun sampleConversation(): ConversationItem {
        val self =
            Person
                .Builder()
                .setName("Me")
                .setKey("self")
                .build()
        val sender =
            Person
                .Builder()
                .setName("Alex")
                .setKey("alex")
                .build()
        val carMsg =
            CarMessage
                .Builder()
                .setSender(sender)
                .setBody(CarText.create("Running 5 min late"))
                .setReceivedTimeEpochMillis(1_700_000_000_000L)
                .setRead(false)
                .build()
        return ConversationItem
            .Builder()
            .setId("conv-1")
            .setTitle(CarText.create("Alex"))
            .setSelf(self)
            .setMessages(listOf(carMsg))
            .setConversationCallback(
                object : ConversationCallback {
                    override fun onMarkAsRead() {}

                    override fun onTextReply(replyText: String) {}
                },
            ).build()
    }

    @Test fun conversationItemInsideListAndSectionedListParsesUnreadAndCallbacks() {
        val conv = sampleConversation()
        val list =
            ListTemplate
                .Builder()
                .setTitle("Messages")
                .setSingleList(ItemList.Builder().addItem(conv).build())
                .build()
        val parsed = HostTemplateParsers.parse(TemplateWrapper.wrap(list)) as HostTemplate.TemplateList
        val row =
            parsed.sections
                .single()
                .rows
                .single()
        assertEquals("Alex", row.title)
        assertEquals(listOf("Running 5 min late"), row.texts)
        assertTrue(row.unread)
        assertNotNull(row.onClick)
        assertEquals("Reply", row.secondaryAction?.title)

        val sectioned =
            ListTemplate
                .Builder()
                .setTitle("Chats")
                .addSectionedList(SectionedItemList.create(ItemList.Builder().addItem(conv).build(), "Unread"))
                .build()
        val parsedSectioned = HostTemplateParsers.parse(TemplateWrapper.wrap(sectioned)) as HostTemplate.TemplateList
        assertEquals("Unread", parsedSectioned.sections.single().header)
        assertTrue(
            parsedSectioned.sections
                .single()
                .rows
                .single()
                .unread,
        )
    }

    @Test fun signInTemplateParsesPinQrProviderAndInputMethods() {
        val pin =
            SignInTemplate
                .Builder(
                    PinSignInMethod("7392"),
                ).setTitle("Pair")
                .setInstructions("Enter PIN")
                .setAdditionalText("5 min")
                .build()
        val parsedPin = HostTemplateParsers.parse(TemplateWrapper.wrap(pin)) as HostTemplate.SignIn
        assertEquals(HostSignInMethod.Pin("7392"), parsedPin.signInMethod)
        assertEquals("5 min", parsedPin.additionalText)

        val qr =
            SignInTemplate
                .Builder(
                    QRCodeSignInMethod(Uri.parse("https://example.com/auth")),
                ).setTitle("Scan")
                .build()
        assertEquals(
            HostSignInMethod.QrCode("https://example.com/auth"),
            (HostTemplateParsers.parse(TemplateWrapper.wrap(qr)) as HostTemplate.SignIn).signInMethod,
        )

        val providerAction =
            Action
                .Builder()
                .setTitle("Account")
                .setOnClickListener(
                    ParkedOnlyOnClickListener.create {
                    },
                ).build()
        val provider = SignInTemplate.Builder(ProviderSignInMethod(providerAction)).setTitle("Sign in").build()
        val providerMethod =
            (
                HostTemplateParsers.parse(
                    TemplateWrapper.wrap(provider),
                ) as HostTemplate.SignIn
            ).signInMethod as HostSignInMethod.Provider
        assertEquals("Account", providerMethod.action?.title)

        val input =
            SignInTemplate
                .Builder(
                    InputSignInMethod
                        .Builder(object : InputCallback {})
                        .setHint("Email")
                        .setDefaultValue("u@e.com")
                        .build(),
                ).setTitle("Email")
                .build()
        val inputMethod =
            (
                HostTemplateParsers.parse(
                    TemplateWrapper.wrap(input),
                ) as HostTemplate.SignIn
            ).signInMethod as HostSignInMethod.Input
        assertEquals("Email", inputMethod.hint)
        assertEquals("u@e.com", inputMethod.defaultValue)
    }

    @Test fun placeListAndRoutePreviewNavigationPreserveMapFlagHeaderAndNavigateAction() {
        val plNav =
            PlaceListNavigationTemplate
                .Builder()
                .setTitle("Charging Stations")
                .setItemList(itemList(row("Fast Charger", "2.1 mi", browse = true)))
                .setActionStrip(ActionStrip.Builder().addAction(action("Filter")).build())
                .build()
        val parsedPl = HostTemplateParsers.parse(TemplateWrapper.wrap(plNav)) as HostTemplate.PlaceList
        assertTrue(parsedPl.showMap)
        assertEquals("Charging Stations", parsedPl.title)
        assertEquals(listOf("Filter"), parsedPl.actions.map { it.title })

        val spanText =
            SpannableString("12 min").apply {
                setSpan(DurationSpan.create(720), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        val routeRow =
            Row
                .Builder()
                .setTitle("Fastest route")
                .addText(CarText.create(spanText))
                .build()
        val routePreview =
            RoutePreviewNavigationTemplate
                .Builder()
                .setTitle("Routes")
                .setNavigateAction(action("Start"))
                .setItemList(
                    ItemList
                        .Builder()
                        .addItem(routeRow)
                        .setOnSelectedListener {}
                        .build(),
                ).build()
        val parsedRoute = HostTemplateParsers.parse(TemplateWrapper.wrap(routePreview)) as HostTemplate.PlaceList
        assertTrue(parsedRoute.showMap)
        assertEquals("Routes", parsedRoute.title)
        assertEquals("Start", parsedRoute.navigateAction?.title)
        assertNotNull(parsedRoute.onItemSelected)
    }
}
