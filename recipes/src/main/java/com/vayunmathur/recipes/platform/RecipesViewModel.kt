package com.vayunmathur.recipes.platform

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.data.ArchiveInstallInfo
import com.vayunmathur.recipes.data.RecipeAnnotation
import com.vayunmathur.recipes.data.RecipesPrefs
import com.vayunmathur.recipes.data.RecipesRepository
import com.vayunmathur.recipes.data.UserRecipe
import com.vayunmathur.recipes.domain.RecipeExportFormat
import com.vayunmathur.recipes.domain.RecipeFilter
import com.vayunmathur.recipes.domain.RecipeItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Main ViewModel for `:recipes`: coordinates Room 3 user recipes and annotations,
 * FTS5 search over the optional `.marecipes` offline archive, portable import/export,
 * archive downloads, and live Cook Mode countdown timers.
 */
class RecipesViewModel(
    application: Application,
    private val savedStateHandle: SavedStateHandle,
    private val repository: RecipesRepository = RecipesRepository.get(application),
    private val prefs: RecipesPrefs = RecipesPrefs(application),
) : AndroidViewModel(application) {
    private val queryFlow = MutableStateFlow(savedStateHandle.get<String>(KEY_QUERY).orEmpty())
    private val filterFlow =
        MutableStateFlow(
            savedStateHandle
                .get<String>(KEY_FILTER)
                ?.let { runCatching { RecipeFilter.valueOf(it) }.getOrNull() }
                ?: RecipeFilter.ALL,
        )
    private val archiveVersionBump = MutableStateFlow(0L)

    private val _uiState = MutableStateFlow(RecipesUiState())
    val uiState: StateFlow<RecipesUiState> = _uiState.asStateFlow()

    private val _archiveState = MutableStateFlow(ArchiveDownloadState())
    val archiveState: StateFlow<ArchiveDownloadState> = _archiveState.asStateFlow()

    private val archiveOps =
        ArchiveSyncOps(
            app = application,
            repository = repository,
            prefs = prefs,
            archiveState = _archiveState,
            onArchiveChanged = { archiveVersionBump.update { it + 1L } },
        )

    private val timers = CookTimerController(application, viewModelScope, _uiState)

    internal val mealPlan = MealPlanController(application, viewModelScope, repository, archiveVersionBump)
    val mealPlanState: StateFlow<MealPlanUiState> get() = mealPlan.state

    private var searchJob: Job? = null
    private var downloadJob: Job? = null

    init {
        observeArchiveInfo()
        observeCatalog()
    }

    private fun observeArchiveInfo() {
        viewModelScope.launch {
            prefs.archiveInfo.collect { info ->
                val diskAvailable = withContext(Dispatchers.IO) { repository.isArchiveAvailable() }
                val diskCount = if (diskAvailable) repository.archiveRecipeCount() else 0L
                val effective =
                    if (diskAvailable && diskCount > 0L) {
                        info.copy(recipeCount = diskCount)
                    } else {
                        ArchiveInstallInfo()
                    }
                _archiveState.update { it.copy(installedInfo = effective) }
                _uiState.update {
                    it.copy(
                        archiveAvailable = diskAvailable && diskCount > 0L,
                        archiveRecipeCount = diskCount,
                    )
                }
            }
        }
    }

    private fun observeCatalog() {
        viewModelScope.launch {
            combine(
                repository.userRecipesFlow,
                repository.annotationsFlow,
                queryFlow,
                filterFlow,
                archiveVersionBump,
            ) { users, annotations, query, filter, _ ->
                CatalogInputs(users, annotations.associateBy { it.recipeKey }, query, filter)
            }.collect { inputs ->
                _uiState.update { it.copy(query = inputs.query, selectedFilter = inputs.filter) }
                runSearch(inputs)
            }
        }
    }

    private fun runSearch(inputs: CatalogInputs) {
        searchJob?.cancel()
        searchJob =
            viewModelScope.launch {
                if (inputs.query.isNotBlank()) delay(SEARCH_DEBOUNCE_MS)
                _uiState.update { it.copy(isSearching = true) }
                val results =
                    repository.searchRecipes(
                        query = inputs.query,
                        filter = inputs.filter,
                        userRecipes = inputs.users,
                        annotations = inputs.annotations,
                    )
                _uiState.update { it.copy(hasLoaded = true, isSearching = false, recipes = results) }
            }
    }

    fun onQueryChange(newQuery: String) {
        savedStateHandle[KEY_QUERY] = newQuery
        queryFlow.value = newQuery
    }

    fun onFilterSelect(filter: RecipeFilter) {
        savedStateHandle[KEY_FILTER] = filter.name
        filterFlow.value = filter
    }

    suspend fun loadRecipe(recipeKey: String): RecipeItem? = repository.getRecipeByKey(recipeKey)

    fun toggleFavorite(recipeKey: String) {
        viewModelScope.launch { repository.toggleFavorite(recipeKey) }
    }

    fun saveRatingAndNotes(
        recipeKey: String,
        rating: Int?,
        notes: String,
    ) {
        viewModelScope.launch {
            repository.saveRatingAndNotes(recipeKey, rating, notes)
            AppMessages.show(getApplication<Application>().getString(R.string.status_notes_saved))
        }
    }

    fun saveDraft(
        draft: RecipeEditorDraft,
        onSaved: (String) -> Unit,
    ) {
        if (!draft.isValid) return
        viewModelScope.launch {
            val savedId = repository.saveUserRecipe(draft.toRecipeItem())
            val key = RecipeItem.userKey(savedId)
            AppMessages.show(getApplication<Application>().getString(R.string.status_recipe_saved))
            withContext(Dispatchers.Main) { onSaved(key) }
        }
    }

    fun deleteUserRecipe(
        recipeId: Long,
        onDeleted: () -> Unit,
    ) {
        viewModelScope.launch {
            repository.deleteUserRecipe(recipeId)
            AppMessages.show(getApplication<Application>().getString(R.string.status_recipe_deleted))
            withContext(Dispatchers.Main) { onDeleted() }
        }
    }

    fun importFromUri(uri: Uri) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val imported =
                runCatching {
                    withContext(Dispatchers.IO) {
                        val parsed = RecipesImportExport.importFromUri(app, uri)
                        repository.importUserRecipes(parsed)
                    }
                }.onFailure { err ->
                    Log.error(TAG, "Import failed for $uri", err)
                }.getOrElse { -1 }

            val msg =
                when {
                    imported > 0 ->
                        app.resources.getQuantityString(
                            R.plurals.status_imported_recipes,
                            imported,
                            imported,
                        )
                    imported == 0 -> app.getString(R.string.error_import_no_recipes)
                    else -> app.getString(R.string.error_import_failed)
                }
            AppMessages.show(msg)
        }
    }

    fun exportToUri(
        recipeKey: String,
        format: RecipeExportFormat,
        uri: Uri,
    ) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val ok =
                runCatching {
                    val recipe = repository.getRecipeByKey(recipeKey) ?: return@launch
                    withContext(Dispatchers.IO) {
                        RecipesImportExport.exportToUri(app, uri, recipe, format)
                    }
                }.onFailure { err ->
                    Log.error(TAG, "Export failed for $recipeKey", err)
                }.isSuccess
            val statusRes = if (ok) R.string.status_export_complete else R.string.error_export_failed
            AppMessages.show(app.getString(statusRes))
        }
    }

    fun checkArchiveManifest() {
        viewModelScope.launch { archiveOps.checkManifest() }
    }

    fun downloadOfflineArchive() {
        if (downloadJob?.isActive == true) return
        downloadJob = viewModelScope.launch { archiveOps.downloadArchive() }
    }

    fun cancelArchiveDownload() {
        downloadJob?.cancel()
        downloadJob = null
    }

    fun removeOfflineArchive() {
        viewModelScope.launch { archiveOps.removeArchive() }
    }

    fun startCookTimer(
        label: String,
        durationSeconds: Long,
    ) = timers.start(label, durationSeconds)

    fun toggleCookTimer(timerId: String) = timers.toggle(timerId)

    fun resetCookTimer(timerId: String) = timers.reset(timerId)

    fun dismissCookTimer(timerId: String) = timers.dismiss(timerId)

    private data class CatalogInputs(
        val users: List<UserRecipe>,
        val annotations: Map<String, RecipeAnnotation>,
        val query: String,
        val filter: RecipeFilter,
    )

    /** Keys and constants for [RecipesViewModel]. */
    companion object {
        private const val TAG = "RecipesViewModel"
        private const val KEY_QUERY = "recipes_query"
        private const val KEY_FILTER = "recipes_filter"
        private const val SEARCH_DEBOUNCE_MS = 120L
    }
}

/** Factory constructing [RecipesViewModel] with its [SavedStateHandle]. */
class RecipesViewModelFactory(
    private val application: Application,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(
        modelClass: Class<T>,
        extras: CreationExtras,
    ): T = RecipesViewModel(application, extras.createSavedStateHandle()) as T
}
