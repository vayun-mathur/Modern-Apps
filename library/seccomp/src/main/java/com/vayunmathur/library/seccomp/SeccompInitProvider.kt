package com.vayunmathur.library.seccomp

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri

/**
 * Installs the pure-Rust seccomp-BPF syscall allowlist automatically at process startup.
 *
 * Merged into every app from `:library:seccomp`'s manifest with `android:initOrder="1000"` so
 * the filter is active across all threads (`SECCOMP_FILTER_FLAG_TSYNC`) before other
 * `ContentProvider`s and `Application.onCreate` execute.
 *
 * Carries no data: every CRUD method is a stub.
 */
class SeccompInitProvider : ContentProvider() {
    override fun onCreate(): Boolean {
        val appContext = context?.applicationContext
        if (appContext != null) {
            runCatching { SeccompSandbox.installForApp(appContext) }
        }
        return true
    }

    override fun query(
        uri: Uri,
        projection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ): Uri? = null

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<String>?,
    ): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<String>?,
    ): Int = 0
}
