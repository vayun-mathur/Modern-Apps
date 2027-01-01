package com.vayunmathur.notes.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.ResultEffect
import com.vayunmathur.notes.R
import com.vayunmathur.notes.Route
import com.vayunmathur.notes.domain.JOURNAL_PAGE_COUNT
import com.vayunmathur.notes.domain.JOURNAL_TODAY_PAGE
import com.vayunmathur.notes.domain.clampJournalDate
import com.vayunmathur.notes.domain.formatJournalIso
import com.vayunmathur.notes.domain.journalDateForPage
import com.vayunmathur.notes.domain.journalPageForDate
import com.vayunmathur.notes.platform.JournalActions
import com.vayunmathur.notes.platform.JournalUiState
import com.vayunmathur.notes.platform.NoteImageStore
import com.vayunmathur.notes.platform.NotesViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.math.abs
import kotlin.time.Clock

private const val TAG = "JournalPage"
private const val SMOOTH_SCROLL_MAX_DAY_GAP = 14

/** Result registry key shared between [JournalPage] and [Route.JournalDatePickerDialog]. */
internal const val JOURNAL_GOTO_DATE_RESULT_KEY = "JournalGotoDate"

/**
 * Binds `Route.Journal` to [JournalScreen]: opens automatically on [today], wires the
 * swipeable day pager, date picker result handling, image import, share, copy, and delete.
 */
@Composable
fun JournalPage(
    backStack: NavBackStack<Route>,
    notesViewModel: NotesViewModel,
    today: LocalDate = remember { Clock.System.todayIn(TimeZone.currentSystemDefault()) },
) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val messenger = rememberMessenger()
    val scope = rememberCoroutineScope()

    val shareNoteLabel = stringResource(R.string.share_note)
    val noteClipLabel = stringResource(R.string.note)
    val noAppMsg = stringResource(R.string.no_app_found)
    val importImageFailedMsg = stringResource(R.string.import_image_failed)
    val copyFailedMsg = stringResource(R.string.copy_note_failed)

    val pagerState =
        rememberPagerState(
            initialPage = JOURNAL_TODAY_PAGE,
            pageCount = { JOURNAL_PAGE_COUNT },
        )
    val selectedDate by remember(today) {
        derivedStateOf { journalDateForPage(pagerState.currentPage, today) }
    }
    val selectedDateIso = formatJournalIso(selectedDate)

    val dayHandles = remember { mutableStateMapOf<String, JournalDayHandle>() }
    var lastSettledIso by remember(today) { mutableStateOf(formatJournalIso(today)) }

    // Flush the day the user just swiped away from so edits persist immediately on page turn.
    LaunchedEffect(pagerState.settledPage, today) {
        val settledIso = formatJournalIso(journalDateForPage(pagerState.settledPage, today))
        if (settledIso != lastSettledIso) {
            dayHandles[lastSettledIso]?.flush?.invoke()
            lastSettledIso = settledIso
        }
    }

    fun jumpToDate(target: LocalDate) {
        val clamped = clampJournalDate(target, today)
        val targetPage = journalPageForDate(clamped, today)
        dayHandles[selectedDateIso]?.flush?.invoke()
        scope.launch {
            if (abs(targetPage - pagerState.currentPage) <= SMOOTH_SCROLL_MAX_DAY_GAP) {
                pagerState.animateScrollToPage(targetPage)
            } else {
                pagerState.scrollToPage(targetPage)
            }
        }
    }

    ResultEffect<LocalDate>(JOURNAL_GOTO_DATE_RESULT_KEY) { picked ->
        jumpToDate(picked)
    }

    var insertAfterId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingImageDateIso by rememberSaveable { mutableStateOf<String?>(null) }

    fun importImage(uri: Uri) {
        val targetIso = pendingImageDateIso ?: selectedDateIso
        val afterId = insertAfterId
        scope.launch {
            val name = withContext(Dispatchers.IO) { NoteImageStore.import(context, uri) }
            if (name != null) {
                dayHandles[targetIso]?.insertImage?.invoke(afterId, name)
            } else {
                messenger.show(importImageFailedMsg)
            }
        }
    }

    val pickImage =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) importImage(uri)
        }

    LaunchedEffect(notesViewModel) {
        notesViewModel.shareRequests.collect { share ->
            launchNoteShareIntent(context, share, shareNoteLabel)
        }
    }

    val activeHandle = dayHandles[selectedDateIso]
    val activeHasContent = activeHandle?.hasContent?.invoke() == true

    JournalScreen(
        state =
            JournalUiState(
                today = today,
                selectedDate = selectedDate,
                currentDayHasContent = activeHasContent,
            ),
        pagerState = pagerState,
        actions =
            object : JournalActions {
                override fun openDatePicker(date: LocalDate) {
                    dayHandles[selectedDateIso]?.flush?.invoke()
                    backStack.add(
                        Route.JournalDatePickerDialog(
                            initialDateIso = formatJournalIso(date),
                            maxDateIso = formatJournalIso(today),
                        ),
                    )
                }

                override fun jumpToToday() {
                    jumpToDate(today)
                }

                override fun copyNote() {
                    val note = dayHandles[selectedDateIso]?.note?.invoke() ?: return
                    scope.launch {
                        val ok = copyNoteToClipboard(context, clipboard, note, noteClipLabel)
                        if (!ok) messenger.show(copyFailedMsg)
                    }
                }

                override fun shareNote() {
                    val note = dayHandles[selectedDateIso]?.note?.invoke() ?: return
                    notesViewModel.requestShare(note)
                }

                override fun deleteNote() {
                    val note = dayHandles[selectedDateIso]?.note?.invoke() ?: return
                    val persistedId = note.id.takeIf { it != 0L }
                    backStack.pushOrReplace(
                        Route.DeleteNoteDialog(
                            noteIds = listOfNotNull(persistedId),
                            syncIds = listOfNotNull(note.syncId.takeIf { it.isNotBlank() }),
                            noteTitle = note.title.trim(),
                            popNoteRoute = false,
                        ),
                    )
                }

                override fun addImage(afterBlockId: String?) {
                    insertAfterId = afterBlockId
                    pendingImageDateIso = selectedDateIso
                    try {
                        pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    } catch (e: ActivityNotFoundException) {
                        Log.status(TAG, "photo picker unavailable", e)
                        messenger.show(noAppMsg)
                    }
                }

                override fun addDrawing(afterBlockId: String?) {
                    dayHandles[selectedDateIso]?.openNewDrawing?.invoke()
                }
            },
    ) { pageDate, onFocusChange ->
        val pageIso = formatJournalIso(pageDate)
        JournalDayEditor(
            dateIso = pageIso,
            notesViewModel = notesViewModel,
            backStack = backStack,
            onFocusChange = onFocusChange,
            onRegisterHandle = { iso, handle ->
                if (handle != null) dayHandles[iso] = handle else dayHandles.remove(iso)
            },
        )
    }
}
