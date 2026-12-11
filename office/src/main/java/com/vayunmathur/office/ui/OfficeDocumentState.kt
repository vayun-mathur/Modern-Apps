package com.vayunmathur.office.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * Full mutable UI state owned by [DocumentScreen]: the dialog flags from
 * [DocumentOverlayState] plus selection state shared with the scaffold body and
 * the chrome state for the menu/find bars.
 *
 * Restored across configuration changes and process death via [DocumentScreenStateSaver].
 */
class DocumentScreenState : DocumentOverlayState() {
    val showSearchState = mutableStateOf(false)
    var showSearch by showSearchState
    val searchQueryState = mutableStateOf("")
    var searchQuery by searchQueryState
    val showFontControlState = mutableStateOf(false)
    var showFontControl by showFontControlState
    val fontSizeMultiplierState = mutableFloatStateOf(1f)
    var fontSizeMultiplier by fontSizeMultiplierState
    val activeRunStartState = mutableIntStateOf(-1)
    var activeRunStart by activeRunStartState
    val activeRunEndState = mutableIntStateOf(-1)
    var activeRunEnd by activeRunEndState
    val activeTableBlockState = mutableIntStateOf(-1)
    var activeTableBlock by activeTableBlockState
    val activeTableRowState = mutableIntStateOf(-1)
    var activeTableRow by activeTableRowState
    val activeTableColState = mutableIntStateOf(-1)
    var activeTableCol by activeTableColState
    val showReplaceBarState = mutableStateOf(false)
    var showReplaceBar by showReplaceBarState
    val replaceTextState = mutableStateOf("")
    var replaceText by replaceTextState
    val matchCaseState = mutableStateOf(false)
    var matchCase by matchCaseState
    val wholeWordState = mutableStateOf(false)
    var wholeWord by wholeWordState
    val showTimerState = mutableStateOf(false)
    var showTimer by showTimerState
    val timerSecondsState = mutableIntStateOf(0)
    var timerSeconds by timerSecondsState
    val selStartState = mutableIntStateOf(0)
    var selStart by selStartState
    val selEndState = mutableIntStateOf(0)
    var selEnd by selEndState
    val fileMenuState = mutableStateOf(false)
    var fileMenu by fileMenuState
    val exportMenuState = mutableStateOf(false)
    var exportMenu by exportMenuState
    val insertMenuState = mutableStateOf(false)
    var insertMenu by insertMenuState
    val viewMenuState = mutableStateOf(false)
    var viewMenu by viewMenuState
    // Hoisted selection for the shared bottom bar (Phase 2).
    val activeCellState: MutableState<Triple<Int, Int, Int>?> = mutableStateOf(null)
    var activeCell by activeCellState
    val activeSlideState = mutableIntStateOf(0)
    var activeSlide by activeSlideState
    val activeSlideElState = mutableIntStateOf(-1)
    var activeSlideEl by activeSlideElState
    val showWordBarState = mutableStateOf(false)
    var showWordBar by showWordBarState
    val findMatchesState: MutableState<List<Int>> = mutableStateOf(emptyList())
    var findMatches by findMatchesState
    val findIndexState = mutableIntStateOf(0)
    var findIndex by findIndexState
    // Replace-image picker: invokes the pending replace action with the chosen bytes. (C4)
    val pendingReplaceState: MutableState<((String, ByteArray) -> Unit)?> = mutableStateOf(null)
    var pendingReplace by pendingReplaceState
}

private val DocumentScreenStateSaver: Saver<DocumentScreenState, Any> = listSaver(
    save = { s ->
        listOf(
            s.showSearch,
            s.searchQuery,
            s.showFontControl,
            s.fontSizeMultiplier,
            s.showReplaceBar,
            s.replaceText,
            s.matchCase,
            s.wholeWord,
            s.showTimer,
            s.timerSeconds,
            s.activeCell?.first ?: -1,
            s.activeCell?.second ?: -1,
            s.activeCell?.third ?: -1,
            s.activeSlide,
            s.activeSlideEl,
            s.showWordBar,
            s.findIndex,
            s.showMetadata,
            s.showShareDialog,
            s.showEnableOnlineDialog,
            s.showUnsavedDialog,
            s.showSettings,
            s.showComments,
            s.showChanges,
            s.showPageSetup,
            s.showHeaderFooter,
        )
    },
    restore = { list ->
        DocumentScreenState().apply {
            showSearch = list[0] as? Boolean ?: false
            searchQuery = list[1] as? String ?: ""
            showFontControl = list[2] as? Boolean ?: false
            fontSizeMultiplier = list[3] as? Float ?: 1f
            showReplaceBar = list[4] as? Boolean ?: false
            replaceText = list[5] as? String ?: ""
            matchCase = list[6] as? Boolean ?: false
            wholeWord = list[7] as? Boolean ?: false
            showTimer = list[8] as? Boolean ?: false
            timerSeconds = list[9] as? Int ?: 0
            val cs = list[10] as? Int ?: -1
            val cr = list[11] as? Int ?: -1
            val cc = list[12] as? Int ?: -1
            activeCell = if (cs >= 0) Triple(cs, cr, cc) else null
            activeSlide = list[13] as? Int ?: 0
            activeSlideEl = list[14] as? Int ?: -1
            showWordBar = list[15] as? Boolean ?: false
            findIndex = list[16] as? Int ?: 0
            showMetadata = list[17] as? Boolean ?: false
            showShareDialog = list[18] as? Boolean ?: false
            showEnableOnlineDialog = list[19] as? Boolean ?: false
            showUnsavedDialog = list[20] as? Boolean ?: false
            showSettings = list[21] as? Boolean ?: false
            showComments = list[22] as? Boolean ?: false
            showChanges = list[23] as? Boolean ?: false
            showPageSetup = list[24] as? Boolean ?: false
            showHeaderFooter = list[25] as? Boolean ?: false
        }
    },
)

@Composable
internal fun rememberDocumentScreenState(): DocumentScreenState =
    rememberSaveable(saver = DocumentScreenStateSaver) { DocumentScreenState() }
