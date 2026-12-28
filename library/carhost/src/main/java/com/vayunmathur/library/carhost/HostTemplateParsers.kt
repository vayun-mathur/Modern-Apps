@file:OptIn(androidx.car.app.annotations.ExperimentalCarApi::class)

package com.vayunmathur.library.carhost

import androidx.car.app.OnDoneCallback
import androidx.car.app.dialer.InCallTemplate
import androidx.car.app.dialer.TelephoneKeypadTemplate
import androidx.car.app.media.model.MediaPlaybackTemplate
import androidx.car.app.messaging.model.ConversationItem
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.CarText
import androidx.car.app.model.Chip
import androidx.car.app.model.ChipSection
import androidx.car.app.model.CondensedItem
import androidx.car.app.model.Distance
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridSection
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.Header
import androidx.car.app.model.Item
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.LongMessageTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.OnClickDelegate
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.PlaceListMapTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.Section
import androidx.car.app.model.SectionedItemList
import androidx.car.app.model.SectionedItemTemplate
import androidx.car.app.model.TabTemplate
import androidx.car.app.model.Template
import androidx.car.app.model.TemplateWrapper
import androidx.car.app.model.signin.InputSignInMethod
import androidx.car.app.model.signin.PinSignInMethod
import androidx.car.app.model.signin.ProviderSignInMethod
import androidx.car.app.model.signin.QRCodeSignInMethod
import androidx.car.app.model.signin.SignInTemplate
import androidx.car.app.navigation.model.LaneDirection
import androidx.car.app.navigation.model.MapTemplate
import androidx.car.app.navigation.model.MapWithContentTemplate
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.PlaceListNavigationTemplate
import androidx.car.app.navigation.model.RoutePreviewNavigationTemplate
import androidx.car.app.navigation.model.RoutingInfo
import androidx.car.app.navigation.model.TravelEstimate
import androidx.core.graphics.drawable.IconCompat
import com.vayunmathur.library.log.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

// Parser dispatch plus per-template row/item helpers; splitting by template kind would
// scatter the shared carText/carIcon/click helpers. FileLength (fatal lint) still caps size.

/** Parses template wrappers into [HostTemplate]. Pure functions, any thread. */
@Suppress("TooManyFunctions", "LargeClass")
object HostTemplateParsers {
    /** Parses one fetched wrapper; null wrapper means "connected, empty". */
    fun parse(
        wrapper: TemplateWrapper?,
        onBackPressed: (() -> Unit)? = null,
    ): HostTemplate {
        val template =
            runCatching { wrapper?.template }.getOrNull()
                ?: return HostTemplate.Pane(loading = true)
        return when (template) {
            is NavigationTemplate -> parseNavigation(template)
            is PlaceListMapTemplate -> parsePlaceList(template, onBackPressed)
            is ListTemplate -> parseList(template, onBackPressed)
            is GridTemplate -> parseGrid(template, onBackPressed)
            is PaneTemplate -> parsePane(template, onBackPressed)
            is SearchTemplate -> parseSearch(template, onBackPressed)
            is MessageTemplate -> parseMessage(template, onBackPressed)
            is LongMessageTemplate -> parseLongMessage(template, onBackPressed)
            else -> parseExtended(template, onBackPressed)
        }
    }

    /** Rarer template kinds, split so [parse] stays under the complexity cap. */
    private fun parseExtended(
        template: Template,
        onBackPressed: (() -> Unit)?,
    ): HostTemplate =
        when (template) {
            is SectionedItemTemplate -> parseSectionedItem(template, onBackPressed)
            is TabTemplate -> parseTab(template, onBackPressed)
            is MediaPlaybackTemplate -> parseMediaPlayback(template, onBackPressed)
            is SignInTemplate -> parseSignIn(template, onBackPressed)
            is InCallTemplate -> parseInCall(template)
            is TelephoneKeypadTemplate -> parseKeypad(template)
            is MapWithContentTemplate -> parseMapWithContent(template, onBackPressed)
            is MapTemplate -> parseLegacyMap(template, onBackPressed)
            is PlaceListNavigationTemplate -> parsePlaceListNavigation(template, onBackPressed)
            is RoutePreviewNavigationTemplate -> parseRoutePreviewNavigation(template, onBackPressed)
            else -> {
                Log.status(TAG, "unhandled template ${template.javaClass.simpleName}; pane fallback")
                HostTemplate.Pane(title = template.javaClass.simpleName)
            }
        }

    private fun parseLegacyMap(
        template: MapTemplate,
        onBackPressed: (() -> Unit)?,
    ): HostTemplate.Pane {
        val actions = actionStripActions(runCatching { template.actionStrip }.getOrNull(), onBackPressed)
        val header = parseHeader(runCatching { template.header }.getOrNull(), onBackPressed)
        val pane =
            runCatching { template.pane }
                .getOrNull()
                ?.let { parsePane(PaneTemplate.Builder(it).build(), onBackPressed) }
        if (pane != null) {
            return pane.copy(
                title = pane.title ?: header?.title,
                header = header ?: pane.header,
                actions = pane.actions + actions,
            )
        }
        val list =
            runCatching { template.itemList }
                .getOrNull()
                ?.let { parseList(ListTemplate.Builder().setSingleList(it).build(), onBackPressed) }
        if (list != null) {
            return HostTemplate.Pane(
                title = list.title ?: header?.title,
                rows = list.sections.flatMap { it.rows },
                loading = list.loading,
                header = header,
                actions = list.actions + actions,
            )
        }
        return HostTemplate.Pane(title = header?.title ?: "Map", header = header, actions = actions)
    }

    private fun parsePlaceListNavigation(
        template: PlaceListNavigationTemplate,
        onBackPressed: (() -> Unit)?,
    ): HostTemplate.PlaceList {
        val header =
            parseHeader(runCatching { template.header }.getOrNull(), onBackPressed)
                ?: legacyHeader(
                    title = carText(runCatching { template.title }.getOrNull()),
                    headerAction = runCatching { template.headerAction }.getOrNull(),
                    onBackPressed = onBackPressed,
                )
        val list = runCatching { template.itemList }.getOrNull()
        return HostTemplate.PlaceList(
            title = header?.title ?: carText(runCatching { template.title }.getOrNull()),
            rows = itemListRows(list),
            loading = runCatching { template.isLoading }.getOrDefault(false),
            header = header,
            actions = actionStripActions(runCatching { template.actionStrip }.getOrNull(), onBackPressed),
            showMap = true,
            mapActions = actionStripActions(runCatching { template.mapActionStrip }.getOrNull(), onBackPressed),
        )
    }

    private fun parseRoutePreviewNavigation(
        template: RoutePreviewNavigationTemplate,
        onBackPressed: (() -> Unit)?,
    ): HostTemplate.PlaceList {
        val header =
            parseHeader(runCatching { template.header }.getOrNull(), onBackPressed)
                ?: legacyHeader(
                    title = carText(runCatching { template.title }.getOrNull()),
                    headerAction = runCatching { template.headerAction }.getOrNull(),
                    onBackPressed = onBackPressed,
                )
        val list = runCatching { template.itemList }.getOrNull()
        val selectedDelegate = runCatching { list?.onSelectedDelegate }.getOrNull()
        val selectedIndex = runCatching { list?.selectedIndex }.getOrNull()
        return HostTemplate.PlaceList(
            title = header?.title ?: carText(runCatching { template.title }.getOrNull()),
            rows = itemListRows(list),
            loading = runCatching { template.isLoading }.getOrDefault(false),
            header = header,
            actions = actionStripActions(runCatching { template.actionStrip }.getOrNull(), onBackPressed),
            showMap = true,
            mapActions = actionStripActions(runCatching { template.mapActionStrip }.getOrNull(), onBackPressed),
            navigateAction =
                runCatching { template.navigateAction }
                    .getOrNull()
                    ?.let { parseAction(it, onBackPressed) },
            selectedIndex = selectedIndex,
            onItemSelected =
                selectedDelegate?.let { delegate ->
                    { index ->
                        dispatchCallback("route select $index") {
                            delegate.sendSelected(index, HostClickCallback)
                        }
                    }
                },
        )
    }

    private fun parseSectionedItem(
        template: SectionedItemTemplate,
        onBackPressed: (() -> Unit)?,
    ): HostTemplate.TemplateList {
        val sections = mutableListOf<HostUiSection>()
        runCatching { template.sections }.getOrNull().orEmpty().forEach { section ->
            sections += parseSection(section)
        }
        val header = parseHeader(runCatching { template.header }.getOrNull(), onBackPressed)
        return HostTemplate.TemplateList(
            title = header?.title,
            sections = sections,
            loading = runCatching { template.isLoading }.getOrDefault(false),
            header = header,
            actions = listActions(runCatching { template.actions }.getOrNull().orEmpty(), onBackPressed),
        )
    }

    private fun parseSection(section: Section<*>): HostUiSection {
        val items = fetchSectionItems(section)
        val rows = items.mapNotNull { item -> parseSectionItem(item) }
        val header =
            carText(runCatching { section.title }.getOrNull())
                ?: carText(runCatching { section.sectionHeader }.getOrNull()?.title)
        return HostUiSection(
            header = header,
            rows = rows,
            chips = section is ChipSection,
            grid = section is GridSection,
        )
    }

    private fun parseSectionItem(item: Item): HostUiRow? =
        when (item) {
            is Row -> parseRow(item)
            is ConversationItem -> parseConversation(item)
            is GridItem -> parseGridSectionItem(item)
            is CondensedItem -> parseCondensedItem(item)
            is Chip -> parseChipItem(item)
            else -> null
        }

    private fun parseGridSectionItem(item: GridItem): HostUiRow? =
        HostUiRow(
            title = carText(runCatching { item.title }.getOrNull()) ?: return null,
            texts = listOfNotNull(carText(runCatching { item.text }.getOrNull())),
            browse = false,
            image = carIcon(runCatching { item.image }.getOrNull()),
            onClick = gridClickAction(runCatching { item.onClickDelegate }.getOrNull()),
        )

    private fun parseCondensedItem(item: CondensedItem): HostUiRow? =
        HostUiRow(
            title = carText(runCatching { item.title }.getOrNull()) ?: return null,
            texts = emptyList(),
            browse = false,
            onClick = gridClickAction(runCatching { item.onClickDelegate }.getOrNull()),
        )

    private fun parseChipItem(item: Chip): HostUiRow? =
        HostUiRow(
            title = carText(runCatching { item.title }.getOrNull()) ?: return null,
            texts = emptyList(),
            browse = false,
            onClick = gridClickAction(runCatching { item.onClickDelegate }.getOrNull()),
        )

    private val callbackExecutor: ExecutorService by lazy {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "ma-auto-carhost-cb").apply { isDaemon = true }
        }
    }

    private fun dispatchCallback(
        label: String,
        block: () -> Unit,
    ) {
        callbackExecutor.execute {
            runCatching(block).onFailure { Log.status(TAG, "$label failed", it) }
        }
    }

    private fun gridClickAction(delegate: OnClickDelegate?): (() -> Unit)? =
        delegate?.let { d ->
            { dispatchCallback("grid item click") { d.sendClick(HostClickCallback) } }
        }

    /** Synchronously fetches a section's items via its range delegate (5s cap). */
    @android.annotation.SuppressLint("RestrictedApi")
    private fun fetchSectionItems(section: Section<*>): List<Item> {
        val delegate = runCatching { section.itemsDelegate }.getOrNull() ?: return emptyList()
        val size = runCatching { delegate.size }.getOrDefault(0)
        if (size <= 0) return emptyList()
        val ref = AtomicReference<List<Item>?>(null)
        val latch = CountDownLatch(1)
        val cb = sectionCallback(ref, latch)
        runCatching { delegate.requestItemRange(0, size - 1, cb) }
            .onFailure {
                Log.status(TAG, "section range fetch failed", it)
                return emptyList()
            }
        try {
            latch.await(FETCH_TIMEOUT_SEC, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        return ref.get().orEmpty()
    }

    private fun sectionCallback(
        ref: AtomicReference<List<Item>?>,
        latch: CountDownLatch,
    ): OnDoneCallback =
        object : OnDoneCallback {
            override fun onSuccess(response: androidx.car.app.serialization.Bundleable?) {
                ref.set(
                    runCatching { response?.get() as? List<*> }
                        .getOrNull()
                        ?.filterIsInstance<Item>(),
                )
                latch.countDown()
            }

            override fun onFailure(response: androidx.car.app.serialization.Bundleable) {
                latch.countDown()
            }
        }

    private fun parseConversation(item: ConversationItem): HostUiRow? {
        val title = carText(runCatching { item.title }.getOrNull()) ?: return null
        val messages = runCatching { item.messages }.getOrNull().orEmpty()
        val snippets =
            messages
                .takeLast(MAX_CONVERSATION_SNIPPETS)
                .mapNotNull { msg ->
                    val body = carText(runCatching { msg.body }.getOrNull()) ?: return@mapNotNull null
                    val senderPrefix =
                        msg.sender
                            ?.name
                            ?.toString()
                            ?.takeIf { it.isNotBlank() && it != title }
                    if (senderPrefix != null) "$senderPrefix: $body" else body
                }
        val unread = messages.any { !runCatching { it.isRead }.getOrDefault(true) }
        val delegate = runCatching { item.conversationCallbackDelegate }.getOrNull()
        val itemActions =
            runCatching { item.actions }
                .getOrNull()
                .orEmpty()
                .mapNotNull { act -> parseAction(act, onBackPressed = null) }
                .take(MAX_CONVERSATION_EXTRA_ACTIONS)
        return HostUiRow(
            title = title,
            texts = snippets,
            browse = true,
            image = carIcon(runCatching { item.icon }.getOrNull()),
            onClick =
                delegate?.let { d ->
                    { dispatchCallback("conversation mark-as-read") { d.sendMarkAsRead(HostClickCallback) } }
                },
            unread = unread,
            secondaryAction =
                delegate?.let { d ->
                    HostUiAction(title = DEFAULT_REPLY_LABEL) {
                        dispatchCallback("conversation quick-reply") {
                            d.sendTextReply(DEFAULT_QUICK_REPLY, HostClickCallback)
                        }
                    }
                },
            largeImage = true,
            isConversation = true,
            extraActions = itemActions,
        )
    }

    private fun parseTab(
        template: TabTemplate,
        onBackPressed: (() -> Unit)?,
    ): HostTemplate.Tabs {
        val delegate = runCatching { template.tabCallbackDelegate }.getOrNull()
        val tabs =
            runCatching { template.tabs }.getOrNull().orEmpty().map { tab ->
                HostUiTab(
                    title = carText(runCatching { tab.title }.getOrNull()),
                    contentId = runCatching { tab.contentId }.getOrNull().orEmpty(),
                    icon = carIcon(runCatching { tab.icon }.getOrNull()),
                )
            }
        val activeId = runCatching { template.activeTabContentId }.getOrNull()
        val content =
            runCatching { template.tabContents }.getOrNull()?.let { contents ->
                runCatching { contents.template }.getOrNull()?.let { inner ->
                    runCatching { parseInner(inner, onBackPressed) }.getOrNull()
                }
            }
        val startAction = runCatching { template.headerAction }.getOrNull()?.let { parseAction(it, onBackPressed) }
        val endAction = runCatching { template.endAction }.getOrNull()?.let { parseAction(it, onBackPressed) }
        val header =
            if (startAction != null || endAction != null) {
                HostUiHeader(
                    startAction = startAction,
                    endActions = listOfNotNull(endAction),
                )
            } else {
                null
            }
        return HostTemplate.Tabs(
            tabs = tabs,
            activeContentId = activeId,
            content = content,
            loading = runCatching { template.isLoading }.getOrDefault(false),
            onTabSelected =
                delegate?.let { d ->
                    { contentId ->
                        dispatchCallback("tab select") { d.sendTabSelected(contentId, HostClickCallback) }
                    }
                },
            header = header,
        )
    }

    private fun parseInner(
        template: Template,
        onBackPressed: (() -> Unit)?,
    ): HostTemplate =
        when (template) {
            is ListTemplate -> parseList(template, onBackPressed)
            is GridTemplate -> parseGrid(template, onBackPressed)
            is PaneTemplate -> parsePane(template, onBackPressed)
            is MessageTemplate -> parseMessage(template, onBackPressed)
            is SearchTemplate -> parseSearch(template, onBackPressed)
            is SectionedItemTemplate -> parseSectionedItem(template, onBackPressed)
            is NavigationTemplate -> parseNavigation(template)
            is PlaceListMapTemplate -> parsePlaceList(template, onBackPressed)
            is PlaceListNavigationTemplate -> parsePlaceListNavigation(template, onBackPressed)
            is RoutePreviewNavigationTemplate -> parseRoutePreviewNavigation(template, onBackPressed)
            is SignInTemplate -> parseSignIn(template, onBackPressed)
            is MediaPlaybackTemplate -> parseMediaPlayback(template, onBackPressed)
            else -> HostTemplate.Pane(title = template.javaClass.simpleName)
        }

    private fun parseMediaPlayback(
        template: MediaPlaybackTemplate,
        onBackPressed: (() -> Unit)?,
    ): HostTemplate.MediaPlayback {
        val header = parseHeader(runCatching { template.header }.getOrNull(), onBackPressed)
        return HostTemplate.MediaPlayback(
            title = header?.title,
            header = header,
        )
    }

    private fun parseSignIn(
        template: SignInTemplate,
        onBackPressed: (() -> Unit)?,
    ): HostTemplate.SignIn {
        val title = carText(runCatching { template.title }.getOrNull())
        val header =
            legacyHeader(
                title = title,
                headerAction = runCatching { template.headerAction }.getOrNull(),
                onBackPressed = onBackPressed,
            )
        val method = parseSignInMethod(runCatching { template.signInMethod }.getOrNull(), onBackPressed)
        return HostTemplate.SignIn(
            title = title,
            message = carText(runCatching { template.instructions }.getOrNull()),
            loading = runCatching { template.isLoading }.getOrDefault(false),
            actions =
                listActions(runCatching { template.actions }.getOrNull().orEmpty(), onBackPressed) +
                    actionStripActions(runCatching { template.actionStrip }.getOrNull(), onBackPressed),
            additionalText = carText(runCatching { template.additionalText }.getOrNull()),
            signInMethod = method,
            header = header,
        )
    }

    private fun parseSignInMethod(
        method: SignInTemplate.SignInMethod?,
        onBackPressed: (() -> Unit)?,
    ): HostSignInMethod? =
        when (method) {
            is PinSignInMethod ->
                carText(runCatching { method.pinCode }.getOrNull())?.let { HostSignInMethod.Pin(it) }
            is QRCodeSignInMethod ->
                runCatching { method.uri.toString() }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?.let { HostSignInMethod.QrCode(it) }
            is ProviderSignInMethod ->
                HostSignInMethod.Provider(
                    action = runCatching { method.action }.getOrNull()?.let { parseAction(it, onBackPressed) },
                )
            is InputSignInMethod -> {
                val delegate = runCatching { method.inputCallbackDelegate }.getOrNull()
                HostSignInMethod.Input(
                    hint = carText(runCatching { method.hint }.getOrNull()),
                    defaultValue = carText(runCatching { method.defaultValue }.getOrNull()).orEmpty(),
                    errorMessage = carText(runCatching { method.errorMessage }.getOrNull()),
                    isPassword = runCatching { method.inputType }.getOrNull() == InputSignInMethod.INPUT_TYPE_PASSWORD,
                    onInputChanged =
                        delegate?.let { d ->
                            { text ->
                                dispatchCallback("sign-in input change") {
                                    d.sendInputTextChanged(text, HostClickCallback)
                                }
                            }
                        },
                    onInputSubmitted =
                        delegate?.let { d ->
                            { text ->
                                dispatchCallback("sign-in input submit") {
                                    d.sendInputSubmitted(text, HostClickCallback)
                                }
                            }
                        },
                )
            }
            else -> null
        }

    private fun parseInCall(template: InCallTemplate): HostTemplate.InCall =
        HostTemplate.InCall(
            title = carText(runCatching { template.title }.getOrNull()),
            texts = runCatching { template.texts }.getOrNull().orEmpty().mapNotNull { carText(it) },
            loading = runCatching { template.isLoading }.getOrDefault(false),
            actions = listActions(runCatching { template.actions }.getOrNull().orEmpty(), null),
        )

    private fun parseKeypad(template: TelephoneKeypadTemplate): HostTemplate.Keypad {
        val primary = runCatching { template.primaryAction }.getOrNull()
        val primaryDelegate = primary?.let { runCatching { it.onClickDelegate }.getOrNull() }
        return HostTemplate.Keypad(
            title = carText(runCatching { template.header }.getOrNull()?.title),
            phoneNumber = runCatching { template.phoneNumber }.getOrNull().orEmpty(),
            onPrimaryAction =
                primaryDelegate?.let { d ->
                    { dispatchCallback("keypad primary action") { d.sendClick(HostClickCallback) } }
                },
            primaryTitle = carText(primary?.let { runCatching { it.title }.getOrNull() }),
        )
    }

    private fun parseMapWithContent(
        template: MapWithContentTemplate,
        onBackPressed: (() -> Unit)?,
    ): HostTemplate.MapWithContent =
        HostTemplate.MapWithContent(
            content =
                runCatching { template.contentTemplate }
                    .getOrNull()
                    ?.let { runCatching { parseInner(it, onBackPressed) }.getOrNull() },
            actions = actionStripActions(runCatching { template.actionStrip }.getOrNull(), onBackPressed),
        )

    /** Parses a [NavigationTemplate] into [HostTemplate.Navigation]. */
    fun parseNavigation(template: NavigationTemplate): HostTemplate.Navigation {
        val routing = runCatching { template.navigationInfo }.getOrNull() as? RoutingInfo
        val step = routing?.currentStep
        val loading = routing?.isLoading == true
        val navigating = routing != null && !loading
        val lanesText =
            step
                ?.lanes
                ?.takeIf { it.isNotEmpty() }
                ?.joinToString("  ") { lane -> laneArrows(lane.directions) }
                ?.takeIf { it.isNotBlank() }
        return HostTemplate.Navigation(
            navigating = navigating,
            loading = loading,
            cue = carText(step?.cue),
            road = carText(step?.road),
            distanceText = routing?.currentDistance?.let { formatDistance(it.displayDistance, it.displayUnit) },
            etaText = runCatching { template.destinationTravelEstimate }.getOrNull()?.let { formatEstimate(it) },
            lanesText = lanesText,
            actions = actionStripActions(runCatching { template.actionStrip }.getOrNull(), null),
        )
    }

    private fun parsePlaceList(
        template: PlaceListMapTemplate,
        onBackPressed: (() -> Unit)?,
    ): HostTemplate.PlaceList {
        val title = carText(runCatching { template.title }.getOrNull())
        val header =
            legacyHeader(
                title = title,
                headerAction = runCatching { template.headerAction }.getOrNull(),
                onBackPressed = onBackPressed,
            )
        return HostTemplate.PlaceList(
            title = title,
            rows = itemListRows(runCatching { template.itemList }.getOrNull()),
            loading = runCatching { template.isLoading }.getOrDefault(false),
            header = header,
            actions = actionStripActions(runCatching { template.actionStrip }.getOrNull(), onBackPressed),
        )
    }

    private fun parseList(
        template: ListTemplate,
        onBackPressed: (() -> Unit)?,
    ): HostTemplate.TemplateList {
        val sections = mutableListOf<HostUiSection>()
        runCatching { template.singleList }.getOrNull()?.let { list ->
            sections += HostUiSection(rows = itemListRows(list))
        }
        runCatching { template.sectionedLists }.getOrNull().orEmpty().forEach { section ->
            sections += parseSection(section)
        }
        val header =
            parseHeader(runCatching { template.header }.getOrNull(), onBackPressed)
                ?: legacyHeader(
                    title = carText(runCatching { template.title }.getOrNull()),
                    headerAction = runCatching { template.headerAction }.getOrNull(),
                    onBackPressed = onBackPressed,
                )
        return HostTemplate.TemplateList(
            title = header?.title ?: carText(runCatching { template.title }.getOrNull()),
            sections = sections,
            loading = runCatching { template.isLoading }.getOrDefault(false),
            header = header,
            actions =
                listActions(runCatching { template.actions }.getOrNull().orEmpty(), onBackPressed) +
                    actionStripActions(runCatching { template.actionStrip }.getOrNull(), onBackPressed),
        )
    }

    private fun parseSection(section: SectionedItemList): HostUiSection =
        HostUiSection(
            header = carText(runCatching { section.header }.getOrNull()),
            rows = itemListRows(runCatching { section.itemList }.getOrNull()),
        )

    private fun parseGrid(
        template: GridTemplate,
        onBackPressed: (() -> Unit)?,
    ): HostTemplate.Grid {
        val header =
            parseHeader(runCatching { template.header }.getOrNull(), onBackPressed)
                ?: legacyHeader(
                    title = carText(runCatching { template.title }.getOrNull()),
                    headerAction = runCatching { template.headerAction }.getOrNull(),
                    onBackPressed = onBackPressed,
                )
        return HostTemplate.Grid(
            title = header?.title ?: carText(runCatching { template.title }.getOrNull()),
            items = gridItems(runCatching { template.singleList }.getOrNull()),
            loading = runCatching { template.isLoading }.getOrDefault(false),
            header = header,
            actions =
                listActions(runCatching { template.actions }.getOrNull().orEmpty(), onBackPressed) +
                    actionStripActions(runCatching { template.actionStrip }.getOrNull(), onBackPressed),
        )
    }

    private fun parsePane(
        template: PaneTemplate,
        onBackPressed: (() -> Unit)?,
    ): HostTemplate.Pane {
        val pane = runCatching { template.pane }.getOrNull()
        val header =
            parseHeader(runCatching { template.header }.getOrNull(), onBackPressed)
                ?: legacyHeader(
                    title = carText(runCatching { template.title }.getOrNull()),
                    headerAction = runCatching { template.headerAction }.getOrNull(),
                    onBackPressed = onBackPressed,
                )
        return HostTemplate.Pane(
            title = header?.title ?: carText(runCatching { template.title }.getOrNull()),
            rows = paneRows(pane),
            loading = runCatching { pane?.isLoading }.getOrDefault(false) == true,
            header = header,
            actions =
                paneActions(pane, onBackPressed) +
                    actionStripActions(runCatching { template.actionStrip }.getOrNull(), onBackPressed),
        )
    }

    private fun parseSearch(
        template: SearchTemplate,
        onBackPressed: (() -> Unit)?,
    ): HostTemplate.Search {
        val delegate = runCatching { template.searchCallbackDelegate }.getOrNull()
        val header =
            legacyHeader(
                title = null,
                headerAction = runCatching { template.headerAction }.getOrNull(),
                onBackPressed = onBackPressed,
            )
        return HostTemplate.Search(
            hint = runCatching { template.searchHint }.getOrNull(),
            initialText = runCatching { template.initialSearchText }.getOrNull().orEmpty(),
            rows = itemListRows(runCatching { template.itemList }.getOrNull()),
            loading = runCatching { template.isLoading }.getOrDefault(false),
            showKeyboardByDefault = runCatching { template.isShowKeyboardByDefault }.getOrDefault(false),
            onSearchTextChanged =
                delegate?.let { d ->
                    { text ->
                        dispatchCallback("search text change") {
                            d.sendSearchTextChanged(text, HostClickCallback)
                        }
                    }
                },
            onSearchSubmitted =
                delegate?.let { d ->
                    { text ->
                        dispatchCallback("search submit") {
                            d.sendSearchSubmitted(text, HostClickCallback)
                        }
                    }
                },
            header = header,
            actions = actionStripActions(runCatching { template.actionStrip }.getOrNull(), onBackPressed),
        )
    }

    private fun parseMessage(
        template: MessageTemplate,
        onBackPressed: (() -> Unit)?,
    ): HostTemplate.Message {
        val header =
            parseHeader(runCatching { template.header }.getOrNull(), onBackPressed)
                ?: legacyHeader(
                    title = carText(runCatching { template.title }.getOrNull()),
                    headerAction = runCatching { template.headerAction }.getOrNull(),
                    onBackPressed = onBackPressed,
                )
        return HostTemplate.Message(
            title = header?.title ?: carText(runCatching { template.title }.getOrNull()),
            message = carText(runCatching { template.message }.getOrNull()),
            loading = runCatching { template.isLoading }.getOrDefault(false),
            header = header,
            actions =
                listActions(runCatching { template.actions }.getOrNull().orEmpty(), onBackPressed) +
                    actionStripActions(runCatching { template.actionStrip }.getOrNull(), onBackPressed),
        )
    }

    private fun parseLongMessage(
        template: LongMessageTemplate,
        onBackPressed: (() -> Unit)?,
    ): HostTemplate.Message {
        val title = carText(runCatching { template.title }.getOrNull())
        val header =
            legacyHeader(
                title = title,
                headerAction = runCatching { template.headerAction }.getOrNull(),
                onBackPressed = onBackPressed,
            )
        return HostTemplate.Message(
            title = title,
            message = carText(runCatching { template.message }.getOrNull()),
            header = header,
            actions =
                listActions(runCatching { template.actions }.getOrNull().orEmpty(), onBackPressed) +
                    actionStripActions(runCatching { template.actionStrip }.getOrNull(), onBackPressed),
        )
    }

    private fun itemListRows(list: ItemList?): List<HostUiRow> {
        val items = runCatching { list?.items }.getOrNull().orEmpty()
        return items.mapNotNull { item ->
            when (item) {
                is Row -> parseRow(item)
                is ConversationItem -> parseConversation(item)
                else -> null
            }
        }
    }

    private fun parseRow(row: Row): HostUiRow? {
        val title = carText(runCatching { row.title }.getOrNull()) ?: return null
        val texts = runCatching { row.texts }.getOrNull().orEmpty().mapNotNull { carText(it) }
        val delegate = runCatching { row.onClickDelegate }.getOrNull()
        val imageType = runCatching { row.rowImageType }.getOrDefault(Row.IMAGE_TYPE_SMALL)
        return HostUiRow(
            title = title,
            texts = texts,
            browse = runCatching { row.isBrowsable }.getOrDefault(false),
            image = carIcon(runCatching { row.image }.getOrNull()),
            onClick =
                delegate?.let { d ->
                    { dispatchCallback("row click: $title") { d.sendClick(HostClickCallback) } }
                },
            largeImage = imageType == Row.IMAGE_TYPE_LARGE,
        )
    }

    private fun gridItems(list: ItemList?): List<HostUiGridItem> {
        val items = runCatching { list?.items }.getOrNull().orEmpty()
        return items.mapNotNull { item ->
            val grid = item as? GridItem ?: return@mapNotNull null
            val title = carText(runCatching { grid.title }.getOrNull()) ?: return@mapNotNull null
            val delegate = runCatching { grid.onClickDelegate }.getOrNull()
            HostUiGridItem(
                title = title,
                text = carText(runCatching { grid.text }.getOrNull()),
                loading = runCatching { grid.isLoading }.getOrDefault(false),
                image = carIcon(runCatching { grid.image }.getOrNull()),
                onClick =
                    delegate?.let { d ->
                        { dispatchCallback("grid click: $title") { d.sendClick(HostClickCallback) } }
                    },
            )
        }
    }

    private fun paneRows(pane: Pane?): List<HostUiRow> =
        runCatching { pane?.rows }.getOrNull().orEmpty().mapNotNull { parseRow(it) }

    private fun paneActions(
        pane: Pane?,
        onBackPressed: (() -> Unit)?,
    ): List<HostUiAction> = listActions(runCatching { pane?.actions }.getOrNull().orEmpty(), onBackPressed)

    private fun listActions(
        actions: List<Action>,
        onBackPressed: (() -> Unit)?,
    ): List<HostUiAction> = actions.mapNotNull { parseAction(it, onBackPressed) }

    private fun actionStripActions(
        strip: ActionStrip?,
        onBackPressed: (() -> Unit)?,
    ): List<HostUiAction> =
        runCatching { strip?.actions }.getOrNull().orEmpty().mapNotNull { parseAction(it, onBackPressed) }

    private fun parseAction(
        action: Action,
        onBackPressed: (() -> Unit)?,
    ): HostUiAction? {
        val type = runCatching { action.type }.getOrDefault(Action.TYPE_CUSTOM)
        val icon = carIcon(runCatching { action.icon }.getOrNull())
        val flags = runCatching { action.flags }.getOrDefault(0)
        val isPrimary = (flags and Action.FLAG_PRIMARY) != 0
        if (type == Action.TYPE_BACK) {
            val delegate = runCatching { action.onClickDelegate }.getOrNull()
            val click =
                when {
                    delegate != null -> {
                        { dispatchCallback("back click") { delegate.sendClick(HostClickCallback) } }
                    }
                    onBackPressed != null -> onBackPressed
                    else -> return null
                }
            val label = carText(runCatching { action.title }.getOrNull()) ?: BACK_LABEL
            return HostUiAction(title = label, icon = icon, isBack = true, onClick = click)
        }
        if (type == Action.TYPE_APP_ICON) {
            return HostUiAction(title = "", icon = icon, isAppIcon = true, onClick = {})
        }
        val title = carText(runCatching { action.title }.getOrNull())
        if (title == null && icon == null) return null
        val delegate = runCatching { action.onClickDelegate }.getOrNull() ?: return null
        val resolvedTitle = title.orEmpty()
        return HostUiAction(
            title = resolvedTitle,
            icon = icon,
            isPrimary = isPrimary,
            onClick = {
                dispatchCallback("action click: $resolvedTitle") { delegate.sendClick(HostClickCallback) }
            },
        )
    }

    private fun parseHeader(
        header: Header?,
        onBackPressed: (() -> Unit)?,
    ): HostUiHeader? {
        if (header == null) return null
        return HostUiHeader(
            title = carText(runCatching { header.title }.getOrNull()),
            startAction = runCatching { header.startHeaderAction }.getOrNull()?.let { parseAction(it, onBackPressed) },
            endActions =
                runCatching { header.endHeaderActions }
                    .getOrNull()
                    .orEmpty()
                    .mapNotNull { parseAction(it, onBackPressed) },
        )
    }

    private fun legacyHeader(
        title: String?,
        headerAction: Action?,
        onBackPressed: (() -> Unit)?,
    ): HostUiHeader? {
        val start = headerAction?.let { parseAction(it, onBackPressed) }
        if (title == null && start == null) return null
        return HostUiHeader(title = title, startAction = start)
    }

    private fun carText(text: CarText?): String? =
        runCatching {
            text?.toCharSequence()?.toString()?.takeIf { it.isNotBlank() }
        }.getOrNull()

    /** Pulls the [IconCompat] out of a car image, if any. */
    private fun carIcon(icon: CarIcon?): IconCompat? = runCatching { icon?.icon }.getOrNull()

    private fun laneArrows(directions: List<LaneDirection>): String =
        directions.joinToString("") { dir ->
            when (runCatching { dir.shape }.getOrNull()) {
                LaneDirection.SHAPE_STRAIGHT -> STRAIGHT_ARROW
                LaneDirection.SHAPE_SLIGHT_LEFT -> SLIGHT_LEFT_ARROW
                LaneDirection.SHAPE_SLIGHT_RIGHT -> SLIGHT_RIGHT_ARROW
                LaneDirection.SHAPE_NORMAL_LEFT -> LEFT_ARROW
                LaneDirection.SHAPE_NORMAL_RIGHT -> RIGHT_ARROW
                LaneDirection.SHAPE_SHARP_LEFT -> SHARP_LEFT_ARROW
                LaneDirection.SHAPE_SHARP_RIGHT -> SHARP_RIGHT_ARROW
                LaneDirection.SHAPE_U_TURN_LEFT -> UTURN_LEFT_ARROW
                LaneDirection.SHAPE_U_TURN_RIGHT -> UTURN_RIGHT_ARROW
                else -> UNKNOWN_ARROW
            }
        }

    private fun formatDistance(
        display: Double,
        unit: Int,
    ): String =
        when (unit) {
            Distance.UNIT_METERS -> "${display.toInt()} m"
            Distance.UNIT_KILOMETERS,
            Distance.UNIT_KILOMETERS_P1,
            -> "${((display * DISTANCE_TENTHS).toInt() / DISTANCE_TENTHS_DOUBLE)} km"
            Distance.UNIT_MILES,
            Distance.UNIT_MILES_P1,
            -> "${((display * DISTANCE_TENTHS).toInt() / DISTANCE_TENTHS_DOUBLE)} mi"
            Distance.UNIT_FEET -> "${display.toInt()} ft"
            else -> "${display.toInt()} m"
        }

    private fun formatEstimate(estimate: TravelEstimate): String? {
        val remaining = runCatching { estimate.remainingTimeSeconds }.getOrNull() ?: return null
        if (remaining <= 0 || remaining == Long.MAX_VALUE) return null
        val minutes = (remaining / SECONDS_PER_MINUTE).toInt()
        return if (minutes < MINUTES_PER_HOUR) {
            "$minutes min"
        } else {
            "${minutes / MINUTES_PER_HOUR} h ${minutes % MINUTES_PER_HOUR} min"
        }
    }

    private const val FETCH_TIMEOUT_SEC = 5L
    private const val DISTANCE_TENTHS = 10
    private const val DISTANCE_TENTHS_DOUBLE = 10.0
    private const val SECONDS_PER_MINUTE = 60
    private const val MINUTES_PER_HOUR = 60
    private const val TAG = "MaAuto.HostTemplates"
    private const val BACK_LABEL = "Back"
    private const val DEFAULT_REPLY_LABEL = "Reply"
    private const val DEFAULT_QUICK_REPLY = "On my way"
    private const val MAX_CONVERSATION_SNIPPETS = 2
    private const val MAX_CONVERSATION_EXTRA_ACTIONS = 2

    private const val STRAIGHT_ARROW = "↑"
    private const val SLIGHT_LEFT_ARROW = "⬉"
    private const val SLIGHT_RIGHT_ARROW = "⬊"
    private const val LEFT_ARROW = "←"
    private const val RIGHT_ARROW = "→"
    private const val SHARP_LEFT_ARROW = "↰"
    private const val SHARP_RIGHT_ARROW = "↱"
    private const val UTURN_LEFT_ARROW = "↩"
    private const val UTURN_RIGHT_ARROW = "↪"
    private const val UNKNOWN_ARROW = "•"
}

/**
 * App-side click callback: the delegate reports back into the app's own
 * dispatch, never the host binder one.
 */
private object HostClickCallback : OnDoneCallback
