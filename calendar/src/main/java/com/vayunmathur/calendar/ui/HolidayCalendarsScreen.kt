package com.vayunmathur.calendar.ui
// DIALOG LOCAL EXCEPTION: holiday language picker is a search-picker over generated holiday data whose selection immediately adds the calendar with that language; a route version needs a country/language result contract, tracked as a follow-up

// SCAFFOLD SEARCH EXCEPTION: language-picker dialog-local search filter in this file; the screen's country search uses the scaffold search parameter

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import com.vayunmathur.calendar.R
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.calendar.Route
import com.vayunmathur.calendar.platform.CalendarViewModel
import com.vayunmathur.calendar.platform.HolidayCalendarManager
import com.vayunmathur.calendar.platform.HolidayToggleAction
import com.vayunmathur.calendar.data.HolidayCountry
import com.vayunmathur.calendar.data.HolidayData
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.res.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HolidayCalendarsScreen(viewModel: CalendarViewModel, backStack: NavBackStack<Route>) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    val countries = remember { HolidayData.countries(context) }
    val allLanguages = remember { HolidayData.languages(context) }
    val languagesByCountry = remember { HolidayData.languagesByCountry(context) }
    var added by remember { mutableStateOf(emptyMap<String, String>()) } // code -> lang
    // Language chosen before a calendar was toggled off, kept only for this
    // screen session so reopening the picker can pre-select it; the calendar
    // name remains the persisted source of truth (see HolidayCalendarManager).
    var rememberedLanguages by remember { mutableStateOf(emptyMap<String, String>()) }
    var busy by remember { mutableStateOf(emptySet<String>()) }
    var query by remember { mutableStateOf("") }
    var showLangPickerFor by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            HolidayCalendarManager.addedCalendars(context).associate { it.first to it.second }
        }
        added = loaded
        rememberedLanguages = rememberedLanguages + loaded
    }

    val filtered = remember(countries, query) {
        if (query.isBlank()) countries
        else countries.filter { it.name.contains(query, ignoreCase = true) }
    }

    suspend fun refreshAdded() {
        val loaded = withContext(Dispatchers.IO) {
            HolidayCalendarManager.addedCalendars(context).associate { it.first to it.second }
        }
        added = loaded
        rememberedLanguages = rememberedLanguages + loaded
    }

    fun addWithLanguage(code: String, displayName: String, langCode: String, langName: String) {
        if (code in busy) return
        rememberedLanguages = rememberedLanguages + (code to langCode)
        busy = busy + code
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    // Remove existing if changing language
                    added[code]?.let { oldLang ->
                        if (oldLang != langCode) HolidayCalendarManager.removeCountry(context, code, oldLang)
                    }
                    HolidayCalendarManager.addCountry(context, code, displayName, langCode, langName)
                }
                refreshAdded()
                viewModel.reloadAll()
            } finally {
                busy = busy - code
            }
        }
    }

    fun removeCountry(code: String) {
        if (code in busy) return
        // Keep the language for a later picker pre-selection in this session.
        val langToRemove = added[code]
        langToRemove?.let { lang -> rememberedLanguages = rememberedLanguages + (code to lang) }
        busy = busy + code
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    langToRemove?.let { lang -> HolidayCalendarManager.removeCountry(context, code, lang) }
                }
                refreshAdded()
                viewModel.reloadAll()
            } finally {
                busy = busy - code
            }
        }
    }

    fun toggleCountry(country: HolidayCountry) {
        if (country.code in busy) return
        val languages = languagesByCountry[country.code].orEmpty()
        when (HolidayCalendarManager.toggleAction(country.code in added, languages)) {
            HolidayToggleAction.Disable -> removeCountry(country.code)
            HolidayToggleAction.EnableDirectly -> {
                val language = HolidayCalendarManager.directLanguage(languages) ?: return
                addWithLanguage(country.code, country.name, language.code, language.name)
            }
            HolidayToggleAction.ShowLanguagePicker -> showLangPickerFor = country.code
        }
    }

    AppScaffold(
        title = stringResource(R.string.holiday_calendars),
        backStack = backStack,
        search = ScaffoldSearch(
            query = query,
            onQueryChange = { query = it },
            placeholder = stringResource(UiR.string.search),
        ),
    ) { paddingValues ->
        Column(Modifier.padding(paddingValues).fillMaxSize()) {
            if (filtered.isEmpty()) {
                EmptyState(
                    title = stringResource(R.string.no_results),
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(filtered, key = { it.code }) { country ->
                        val langCode = added[country.code]
                        val isAdded = langCode != null
                        val isBusy = country.code in busy
                        val langName = allLanguages.find { it.code == langCode }?.name ?: "English"

                        ListItem(
                            content = { Text(country.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = if (isAdded) {
                                { Text(langName, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            } else null,
                            modifier = Modifier.fillMaxWidth().clickable(enabled = !isBusy) {
                                toggleCountry(country)
                            },
                            trailingContent = {
                                if (isBusy) {
                                    Text(stringResource(R.string.loading))
                                } else {
                                    Switch(
                                        checked = isAdded,
                                        onCheckedChange = { toggleCountry(country) },
                                    )
                                }
                            },
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    // Language picker dialog
    showLangPickerFor?.let { countryCode ->
        val country = countries.find { it.code == countryCode } ?: return@let
        val languages = remember(countryCode) {
            languagesByCountry[countryCode] ?: HolidayData.languagesForCountry(context, countryCode)
        }
        val selectedLanguage = HolidayCalendarManager.pickerSelectedLanguage(
            added[countryCode],
            rememberedLanguages[countryCode],
        )
        var langQuery by remember(countryCode) { mutableStateOf("") }
        val filteredLangs = remember(languages, langQuery) {
            if (langQuery.isBlank()) languages
            else languages.filter { it.name.contains(langQuery, ignoreCase = true) || it.code.contains(langQuery, ignoreCase = true) }
        }

        AlertDialog(
            onDismissRequest = { showLangPickerFor = null },
            title = { Text(stringResource(R.string.choose_language)) },
            text = {
                Column {
                    OutlinedTextField(
                        value = langQuery,
                        onValueChange = { langQuery = it },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        label = { Text(stringResource(UiR.string.search)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    )
                    if (filteredLangs.isEmpty()) {
                        Text(
                            stringResource(R.string.no_results),
                            modifier = Modifier.padding(12.dp),
                        )
                    } else {
                        LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                            items(filteredLangs, key = { it.code }) { lang ->
                                val isSelected = selectedLanguage == lang.code
                                Row(modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        addWithLanguage(countryCode, country.name, lang.code, lang.name)
                                        showLangPickerFor = null
                                    }
                                    .padding(12.dp)) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text(text = lang.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(text = lang.code, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (isSelected) {
                                        Text("✓")
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { showLangPickerFor = null }) { Text(stringResource(UiR.string.close)) }
            }
        )
    }
}
