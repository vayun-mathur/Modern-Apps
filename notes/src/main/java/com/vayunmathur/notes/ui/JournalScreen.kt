package com.vayunmathur.notes.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconArrowDropDown
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCopy
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconShare
import com.vayunmathur.library.ui.IconToday
import com.vayunmathur.library.ui.OdfMarkdownEditorController
import com.vayunmathur.library.ui.Text
import com.vayunmathur.notes.R
import com.vayunmathur.notes.domain.journalDateForPage
import com.vayunmathur.notes.platform.JournalActions
import com.vayunmathur.notes.platform.JournalUiState
import com.vayunmathur.notes.ui.components.NoteEditorBottomBar
import kotlinx.datetime.LocalDate

/**
 * Single-screen swipeable daily journal, stateless so it can be rendered from `@Preview`
 * screenshot tests and unit tests.
 *
 * The top app bar displays the formatted date (tappable to open the past-only date picker,
 * matching `:calendar`), and the body hosts a [HorizontalPager] anchored at [JournalUiState.today]
 * so swiping right turns back to earlier days and swiping left advances up to today.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JournalScreen(
    state: JournalUiState,
    actions: JournalActions,
    pagerState: PagerState,
    modifier: Modifier = Modifier,
    pageContent: @Composable (LocalDate, (String?, OdfMarkdownEditorController?) -> Unit) -> Unit,
) {
    var focusedBlockId by rememberSaveable { mutableStateOf<String?>(null) }
    var activeController by remember { mutableStateOf<OdfMarkdownEditorController?>(null) }

    // Turning the page retargets the formatting toolbar to the newly active day.
    LaunchedEffect(pagerState.currentPage) {
        focusedBlockId = null
        activeController = null
    }

    val dateTitle =
        if (state.selectedDate == state.today) {
            stringResource(R.string.journal_today_title, DateString.monthDayYear(state.selectedDate))
        } else {
            DateString.dateWeekday(state.selectedDate)
        }
    val selectDateDesc = stringResource(R.string.journal_select_date_description, dateTitle)

    AppScaffold(
        title = {
            Row(
                modifier =
                    Modifier
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button) { actions.openDatePicker(state.selectedDate) }
                        .semantics(mergeDescendants = true) { contentDescription = selectDateDesc },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = dateTitle,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconArrowDropDown()
            }
        },
        modifier = modifier,
        actions = {
            if (state.selectedDate != state.today) {
                IconButton(onClick = { actions.jumpToToday() }) { IconToday() }
            }
            IconButton(
                onClick = { actions.copyNote() },
                enabled = state.currentDayHasContent,
            ) { IconCopy() }
            IconButton(
                onClick = { actions.shareNote() },
                enabled = state.currentDayHasContent,
            ) { IconShare() }
            IconButton(
                onClick = { actions.deleteNote() },
                enabled = state.currentDayHasContent,
            ) { IconDelete() }
        },
        bottomBar = {
            NoteEditorBottomBar(
                activeController = activeController,
                focusedBlockId = focusedBlockId,
                onAddImage = actions::addImage,
                onAddDrawing = actions::addDrawing,
            )
        },
    ) { pad ->
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.padding(pad).fillMaxSize(),
            key = { page -> journalDateForPage(page, state.today).toEpochDays() },
        ) { page ->
            val date = journalDateForPage(page, state.today)
            pageContent(date) { blockId, controller ->
                if (pagerState.currentPage == page) {
                    focusedBlockId = blockId
                    activeController = controller
                }
            }
        }
    }
}
