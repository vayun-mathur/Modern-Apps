package com.vayunmathur.code.platform
import androidx.lifecycle.viewModelScope
import com.vayunmathur.code.domain.syntax.Language
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.vayunmathur.code.R
import com.vayunmathur.code.data.FileEntry
import com.vayunmathur.code.data.FileFiles
import com.vayunmathur.code.domain.GitIgnore
import com.vayunmathur.code.domain.parseGitIgnore
import com.vayunmathur.library.util.AppMessages

internal const val MAX_SEARCH_RESULTS = 500
internal const val MAX_MATCHES_PER_FILE = 50
internal const val MAX_SEARCH_FILE_SIZE = 500_000
internal const val MAX_PROJECT_FILES = 5000
internal const val MAX_RECENT_FILES = 15
internal val SKIP_DIRS = setOf(".git", "node_modules", "build", ".gradle", ".idea")

internal fun EditorViewModel.searchProjectImpl(query: String, caseSensitive: Boolean, useRegex: Boolean) {
    val root = rootDir ?: return
    searchJob?.cancel()
    if (query.isBlank()) {
        searchResults.clear()
        isSearching = false
        return
    }
    isSearching = true
    searchResults.clear()
    searchJob = viewModelScope.launch {
        val collected = withContext(Dispatchers.IO) {
            collectSearchResults(root, query, caseSensitive, useRegex)
        }
        searchResults.clear()
        searchResults.addAll(collected)
        isSearching = false
    }
}

private suspend fun collectSearchResults(
    root: File,
    query: String,
    caseSensitive: Boolean,
    useRegex: Boolean,
): List<SearchResult> {
    val out = ArrayList<SearchResult>()
    val ignore = loadGitIgnore(root)
    val stack = ArrayDeque<File>()
    val visited = HashSet<String>()
    runCatching { root.canonicalPath }.getOrNull()?.let { visited.add(it) }
    stack.addLast(root)
    while (stack.isNotEmpty() && out.size < MAX_SEARCH_RESULTS) {
        currentCoroutineContext().ensureActive()
        collectSearchDir(stack.removeLast(), root, ignore, query, caseSensitive, useRegex, out, stack, visited)
    }
    return out
}

private fun collectSearchDir(
    dir: File,
    root: File,
    ignore: GitIgnore,
    query: String,
    caseSensitive: Boolean,
    useRegex: Boolean,
    out: MutableList<SearchResult>,
    stack: ArrayDeque<File>,
    visited: MutableSet<String>,
) {
    val children = runCatching { FileFiles.listChildren(dir) }.getOrDefault(emptyList())
    for (child in children) {
        if (out.size >= MAX_SEARCH_RESULTS) return
        collectSearchChild(child, root, ignore, query, caseSensitive, useRegex, out, stack, visited)
    }
}

private fun collectSearchChild(
    child: FileEntry,
    root: File,
    ignore: GitIgnore,
    query: String,
    caseSensitive: Boolean,
    useRegex: Boolean,
    out: MutableList<SearchResult>,
    stack: ArrayDeque<File>,
    visited: MutableSet<String>,
) {
    val rel = relativeTo(root, child.file)
    if (child.isDirectory) {
        if (child.name !in SKIP_DIRS && !ignore.isIgnored(rel, true)) {
            val canon = runCatching { child.file.canonicalPath }.getOrNull()
            if (canon != null && visited.add(canon)) stack.addLast(child.file)
        }
        return
    }
    val searchable =
        !ignore.isIgnored(rel, false) &&
            Language.fromFileName(child.name) != Language.PLAINTEXT &&
            child.file.length() <= MAX_SEARCH_FILE_SIZE
    if (!searchable) return
    val text = runCatching { FileFiles.readText(child.file) }.getOrNull() ?: return
    val matches = findLineMatches(text, query, caseSensitive, useRegex, MAX_MATCHES_PER_FILE)
    for (m in matches) {
        if (out.size >= MAX_SEARCH_RESULTS) break
        out.add(SearchResult(child.file.absolutePath, child.name, m.line, m.preview))
    }
}

internal fun EditorViewModel.openSearchResultImpl(result: SearchResult) {
    addRecentFile(result.path)
    val existing = tabs.indexOfFirst { it.key == result.path }
    if (existing >= 0) {
        currentIndex = existing
        actions.goToLine(result.line)
        saveSession()
        return
    }
    val file = File(result.path)
    viewModelScope.launch {
        val tab = makeFileTab(file, result.name)
        if (tab == null) {
            AppMessages.show(context.getString(R.string.error_open_file, result.name))
            return@launch
        }
        val dup = tabs.indexOfFirst { it.key == result.path }
        if (dup >= 0) {
            currentIndex = dup
        } else {
            tabs.add(tab)
            currentIndex = tabs.lastIndex
        }
        this@openSearchResultImpl.actions.goToLine(result.line)
        saveSession()
    }
}

/** Rebuilds the cached project-file list by walking the open folder off the main thread. */
internal fun EditorViewModel.refreshProjectFilesImpl() {
    val root = rootDir ?: return
    projectFilesJob?.cancel()
    projectFilesJob = viewModelScope.launch {
        val collected = withContext(Dispatchers.IO) {
            collectProjectFiles(root)
        }
        projectFiles.clear()
        projectFiles.addAll(collected)
    }
}

private suspend fun EditorViewModel.collectProjectFiles(root: File): List<ProjectFileEntry> {
    val out = ArrayList<ProjectFileEntry>()
    val ignore = loadGitIgnore(root)
    val stack = ArrayDeque<File>()
    val visited = HashSet<String>()
    runCatching { root.canonicalPath }.getOrNull()?.let { visited.add(it) }
    stack.addLast(root)
    while (stack.isNotEmpty() && out.size < MAX_PROJECT_FILES) {
        currentCoroutineContext().ensureActive()
        collectProjectDir(stack.removeLast(), root, ignore, out, stack, visited)
    }
    return out.sortedBy { it.relativePath.lowercase() }
}

private fun EditorViewModel.collectProjectDir(
    dir: File,
    root: File,
    ignore: GitIgnore,
    out: MutableList<ProjectFileEntry>,
    stack: ArrayDeque<File>,
    visited: MutableSet<String>,
) {
    val children = runCatching { FileFiles.listChildren(dir) }.getOrDefault(emptyList())
    for (child in children) {
        if (out.size >= MAX_PROJECT_FILES) return
        collectProjectChild(child, root, ignore, out, stack, visited)
    }
}

private fun EditorViewModel.collectProjectChild(
    child: FileEntry,
    root: File,
    ignore: GitIgnore,
    out: MutableList<ProjectFileEntry>,
    stack: ArrayDeque<File>,
    visited: MutableSet<String>,
) {
    val rel = relativeTo(root, child.file)
    if (child.isDirectory) {
        if (child.name !in SKIP_DIRS && !ignore.isIgnored(rel, true)) {
            val canon = runCatching { child.file.canonicalPath }.getOrNull() ?: return
            if (visited.add(canon)) stack.addLast(child.file)
        }
        return
    }
    if (ignore.isIgnored(rel, false)) return
    out.add(toProjectEntry(child.file))
}

/** Reads and parses the project root `.gitignore`, or returns an empty matcher. */
internal fun loadGitIgnore(root: File): GitIgnore = runCatching {
    val f = File(root, ".gitignore")
    if (f.isFile) parseGitIgnore(f.readText()) else GitIgnore.EMPTY
}.getOrDefault(GitIgnore.EMPTY)

/** Path of [file] relative to [root] (falling back to the bare name when not under root). */
internal fun relativeTo(root: File, file: File): String {
    val rp = root.absolutePath
    val ap = file.absolutePath
    return if (ap.startsWith(rp + File.separator)) ap.substring(rp.length + 1) else file.name
}

/** Builds the display entry for [file], with a path relative to the open root when possible. */
internal fun EditorViewModel.toProjectEntry(file: File): ProjectFileEntry {
    val abs = file.absolutePath
    val rootPath = rootDir?.absolutePath
    val rel = if (rootPath != null && abs.startsWith(rootPath + File.separator)) {
        abs.substring(rootPath.length + 1)
    } else {
        abs
    }
    return ProjectFileEntry(abs, file.name, rel)
}

/** Records [path] as the most-recently-opened file and persists the capped list. */
internal fun EditorViewModel.addRecentFile(path: String) {
    recentPaths.remove(path)
    recentPaths.add(0, path)
    while (recentPaths.size > MAX_RECENT_FILES) recentPaths.removeAt(recentPaths.lastIndex)
    viewModelScope.launch { prefs.setRecentFiles(recentPaths.toList()) }
}
