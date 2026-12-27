package com.vayunmathur.news.platform

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import com.vayunmathur.news.data.CachedArticle
import com.vayunmathur.news.data.NewsPrefs
import com.vayunmathur.news.data.NewsRepository
import com.vayunmathur.news.data.toCachedArticle
import com.vayunmathur.news.data.toFeedArticle
import com.vayunmathur.news.domain.DeviceLanguages
import com.vayunmathur.news.domain.FeedArticle
import com.vayunmathur.news.domain.NewsCategory
import com.vayunmathur.news.domain.SourceCatalog
import com.vayunmathur.news.domain.Story
import com.vayunmathur.news.domain.StoryGrouping

internal class CorpusIndex(
    val allStories: List<Story>,
    val languageMatchedStories: List<Story>,
    val storiesById: Map<String, Story>,
    val storiesByArticleUrl: Map<String, Story>,
    val cachedByUrl: Map<String, CachedArticle>,
    val suggestedSources: List<String> = emptyList(),
    val suggestedTopics: List<String> = DEFAULT_SUGGESTED_TOPICS,
) {
    companion object {
        val DEFAULT_SUGGESTED_TOPICS: List<String> = NewsCategory.entries.map { it.name.lowercase() }

        val EMPTY =
            CorpusIndex(
                allStories = emptyList(),
                languageMatchedStories = emptyList(),
                storiesById = emptyMap(),
                storiesByArticleUrl = emptyMap(),
                cachedByUrl = emptyMap(),
            )
    }
}

internal fun buildCorpusIndexFromFreshFeed(
    freshArticles: List<FeedArticle>,
    existingByUrl: Map<String, CachedArticle>,
    bookmarkedUrls: Set<String>,
    allowedLanguages: Set<String>,
): CorpusIndex {
    if (freshArticles.isEmpty()) return CorpusIndex.EMPTY
    val now = System.currentTimeMillis()
    val mergedCached = HashMap<String, CachedArticle>(((existingByUrl.size + freshArticles.size) * 4) / 3 + 1)
    mergedCached.putAll(existingByUrl)
    val mergedFeed = ArrayList<FeedArticle>(mergedCached.size + freshArticles.size)
    val freshUrls = HashSet<String>((freshArticles.size * 4) / 3 + 1)
    for (article in freshArticles) {
        freshUrls.add(article.url)
        val bookmarked = article.url in bookmarkedUrls || existingByUrl[article.url]?.bookmarked == true
        mergedCached[article.url] = article.toCachedArticle(fetchedAtMillis = now, bookmarked = bookmarked)
        mergedFeed.add(article)
    }
    if (existingByUrl.isNotEmpty()) {
        for ((url, oldRow) in existingByUrl) {
            if (url !in freshUrls) mergedFeed.add(oldRow.toFeedArticle())
        }
    }
    return finishCorpusIndex(mergedFeed, mergedCached, allowedLanguages)
}

internal fun buildCorpusIndex(
    rows: List<CachedArticle>,
    allowedLanguages: Set<String>,
): CorpusIndex {
    if (rows.isEmpty()) return CorpusIndex.EMPTY
    val feedArticles = ArrayList<FeedArticle>(rows.size)
    val cachedByUrl = HashMap<String, CachedArticle>((rows.size * 4) / 3 + 1)
    for (row in rows) {
        feedArticles.add(row.toFeedArticle())
        cachedByUrl[row.url] = row
    }
    return finishCorpusIndex(feedArticles, cachedByUrl, allowedLanguages)
}

private fun finishCorpusIndex(
    feedArticles: List<FeedArticle>,
    cachedByUrl: Map<String, CachedArticle>,
    allowedLanguages: Set<String>,
): CorpusIndex {
    val allStories = StoryGrouping.group(feedArticles)
    val languageMatched =
        if (allowedLanguages.isEmpty()) {
            allStories
        } else {
            allStories.filter { it.matchesLanguages(allowedLanguages) }
        }
    val storiesById = HashMap<String, Story>((allStories.size * 4) / 3 + 1)
    val storiesByArticleUrl = HashMap<String, Story>((feedArticles.size * 4) / 3 + 1)
    for (story in allStories) {
        storiesById[story.id] = story
        for (article in story.articles) {
            storiesByArticleUrl[article.url] = story
        }
    }
    val (suggestedSources, suggestedTopics) = computeCuratedSuggestions(languageMatched)
    return CorpusIndex(
        allStories = allStories,
        languageMatchedStories = languageMatched,
        storiesById = storiesById,
        storiesByArticleUrl = storiesByArticleUrl,
        cachedByUrl = cachedByUrl,
        suggestedSources = suggestedSources,
        suggestedTopics = suggestedTopics,
    )
}

private const val MAX_SUGGESTED_SOURCES = 10

internal fun computeCuratedSuggestions(stories: List<Story>): Pair<List<String>, List<String>> {
    val sourceCounts = HashMap<String, Int>()
    val extraTopics = LinkedHashSet<String>()
    for (story in stories) {
        for (article in story.articles) {
            val label = SourceCatalog.byId(article.sourceId)?.name ?: article.sourceId
            if (label.isNotBlank()) {
                sourceCounts[label] = (sourceCounts[label] ?: 0) + 1
            }
            for (topic in article.topics) {
                val norm = topic.trim().lowercase()
                if (norm.isNotEmpty()) extraTopics.add(norm)
            }
        }
    }
    val topSources =
        sourceCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(MAX_SUGGESTED_SOURCES)
            .map { it.key }
    val topics =
        (CorpusIndex.DEFAULT_SUGGESTED_TOPICS + extraTopics.sorted())
            .distinct()
    return topSources to topics
}

/**
 * Every language installed on the device, as primary subtags: the
 * system locale list (Settings -> Languages / region settings), which
 * carries all installed languages in user order — not only the
 * currently selected UI language.
 */
internal fun deviceLanguagePrimaries(context: android.content.Context): Set<String> {
    val localeList =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(android.app.LocaleManager::class.java)?.systemLocales
                ?: android.content.res.Resources
                    .getSystem()
                    .configuration.locales
        } else {
            @Suppress("DEPRECATION")
            android.content.res.Resources
                .getSystem()
                .configuration.locales
        }
    val tags =
        (0 until localeList.size()).mapNotNull { i ->
            localeList.get(i)?.let { locale -> locale.toLanguageTag() + "|" + locale.language }
        }
    return DeviceLanguages.primaryLanguages(tags.flatMap { it.split('|') })
}

/** Factory wiring the repository, prefs, and saved-state handle into [NewsViewModel]. */
class NewsViewModelFactory(
    private val application: Application,
    private val repository: NewsRepository,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(
        modelClass: Class<T>,
        extras: CreationExtras,
    ): T =
        NewsViewModel(
            application = application,
            repository = repository,
            prefs = NewsPrefs(application),
            savedStateHandle = extras.createSavedStateHandle(),
        ) as T

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        NewsViewModel(application, repository, NewsPrefs(application)) as T
}
