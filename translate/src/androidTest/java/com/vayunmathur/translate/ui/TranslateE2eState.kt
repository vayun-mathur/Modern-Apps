package com.vayunmathur.translate.ui

import android.content.Context
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.translate.data.TranslateRepository
import com.vayunmathur.translate.data.TranslateSettings
import com.vayunmathur.translate.domain.Languages
import com.vayunmathur.translate.platform.NllbModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

internal data class SeedRecord(
    val sourceText: String,
    val translatedText: String,
    val sourceLang: String,
    val targetLang: String,
    val isFavorite: Boolean = false,
)

/**
 * Isolated offline state helpers for `:translate` E2E tests:
 * - Preserves any pre-installed real NLLB weights on disk untouched.
 * - Creates sparse gate-pass files + `verified_*` DataStore markers when real
 *   weights are absent so in-app routes are testable offline without waiting on
 *   network downloads, and removes them cleanly on [cleanup].
 * - Resets `TranslateSettings` and clears/seeds `TranslateRepository` with
 *   deterministic fixtures.
 */
internal class TranslateE2eState(
    private val context: Context,
) {
    private var stubInstalled = false

    fun hasRealModelFiles(): Boolean {
        val root = context.getExternalFilesDir(null) ?: return false
        return NllbModel.FILES.all { item ->
            val file = File(root, item.fileName)
            val expected = item.expectedBytes
            if (!file.isFile || (expected != null && file.length() != expected)) return@all false
            hasNonZeroHeader(file)
        }
    }

    fun prepareGatePass() {
        val ds = DataStoreUtils.getInstance(context)
        runBlocking { ds.snapshot() }
        if (hasRealModelFiles()) return
        val root =
            checkNotNull(context.getExternalFilesDir(null)) {
                "external files dir unavailable"
            }
        for (item in NllbModel.FILES) {
            val file = File(root, item.fileName)
            file.parentFile?.mkdirs()
            val expected = item.expectedBytes ?: 1L
            RandomAccessFile(file, "rw").use { it.setLength(expected) }
            item.sha256?.let { sha ->
                runBlocking { ds.setString("verified_${item.fileName}", sha) }
            }
        }
        stubInstalled = true
    }

    fun prepareModelAbsent() {
        if (hasRealModelFiles()) return
        val root = context.getExternalFilesDir(null)
        val ds = DataStoreUtils.getInstance(context)
        val keysToClear = mutableListOf<String>()
        for (item in NllbModel.FILES) {
            if (root != null) {
                File(root, item.fileName).delete()
                File(root, "${item.fileName}.part").delete()
            }
            keysToClear.add("verified_${item.fileName}")
            keysToClear.add("progress_${item.fileName}")
            keysToClear.add("speed_${item.fileName}")
        }
        runBlocking { ds.removeKeys(keysToClear) }
        stubInstalled = false
    }

    fun cleanup() {
        if (stubInstalled) {
            prepareModelAbsent()
        }
    }

    fun resetLanguages(
        source: String = Languages.AUTO.code,
        target: String = TranslateE2eHarness.DEFAULT_TARGET_CODE,
    ) {
        val settings = TranslateSettings(context)
        runBlocking {
            settings.setSource(source)
            settings.setTarget(target)
        }
    }

    fun clearAllHistory() {
        val repo = TranslateRepository.get(context)
        runBlocking {
            for (record in repo.history.first()) {
                repo.delete(record)
            }
        }
    }

    fun seedHistory(records: List<SeedRecord>) {
        val repo = TranslateRepository.get(context)
        runBlocking {
            for (entry in records) {
                repo.record(entry.sourceText, entry.translatedText, entry.sourceLang, entry.targetLang)
                if (entry.isFavorite) {
                    val inserted =
                        repo.history.first().first {
                            it.sourceText == entry.sourceText &&
                                it.sourceLang == entry.sourceLang &&
                                it.targetLang == entry.targetLang
                        }
                    repo.setFavorite(inserted.id, true)
                }
            }
        }
    }

    private fun hasNonZeroHeader(file: File): Boolean =
        try {
            file.inputStream().use { stream ->
                val buf = ByteArray(HEADER_PROBE_BYTES)
                val read = stream.read(buf)
                read > 0 && (0 until read).any { buf[it].toInt() != 0 }
            }
        } catch (ignored: IOException) {
            false
        }

    private companion object {
        private const val HEADER_PROBE_BYTES = 16
    }
}
