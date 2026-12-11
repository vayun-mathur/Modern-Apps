package com.vayunmathur.logviewer.provider

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.LruCache
import com.vayunmathur.library.log.Log
import com.vayunmathur.logviewer.BuildConfig
import com.vayunmathur.logviewer.domain.LogDocument
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Hands a log to another app as a `content:` Uri without it ever touching storage.
 *
 * Sharing needs a Uri, and the two obvious ways to make one are both wrong here. Putting the bytes
 * in the Intent breaks the binder transaction limit on any real log. Writing a file means a log
 * sitting in cache afterwards, readable by anything with the Uri, and something has to delete it.
 *
 * So the bytes stay in this process, gzipped - a log compresses by roughly an order of magnitude,
 * and the cache is bounded at 40 MiB of *compressed* data so that a few large shares cannot grow
 * the heap without limit. A Uri stays valid until the process dies or its entry is evicted, which
 * is the whole life of a share.
 */
class BlobProvider :
    ContentProvider(),
    ContentProvider.PipeDataWriter<ByteArray> {
    override fun onCreate(): Boolean = true

    /**
     * Streamed through a pipe rather than a `SharedMemory` fd. The receiving app sees an ordinary
     * readable stream either way, and `openPipeHelper` is public API where `SharedMemory.getFdDup`
     * is not.
     */
    @Throws(FileNotFoundException::class)
    override fun openFile(
        uri: Uri,
        mode: String,
    ): ParcelFileDescriptor {
        Log.dev(TAG, "openFile $uri, mode $mode, caller $callingPackage")
        if (mode != "r") {
            throw SecurityException("BlobProvider is read-only: mode=$mode")
        }
        val entry = entryFor(uri) ?: throw FileNotFoundException()
        return openPipeHelper(uri, LogDocument.MIME_TYPE, null, entry.gzipped, this)
    }

    override fun writeDataToPipe(
        output: ParcelFileDescriptor,
        uri: Uri,
        mimeType: String,
        opts: Bundle?,
        args: ByteArray?,
    ) {
        if (args == null) {
            try {
                output.close()
            } catch (e: IOException) {
                Log.dev(TAG, "unable to close pipe for $uri", e)
            }
            return
        }
        try {
            ParcelFileDescriptor.AutoCloseOutputStream(output).use { stream ->
                GZIPInputStream(ByteArrayInputStream(args)).use { it.copyTo(stream) }
            }
        } catch (e: IOException) {
            // Normal: the reader is free to stop early, which closes its end of the pipe.
            Log.dev(TAG, "pipe closed while writing $uri", e)
        }
    }

    override fun getType(uri: Uri): String = LogDocument.MIME_TYPE

    /**
     * The share sheet asks for the display name and size before it asks for the bytes, and shows
     * the Uri's last path segment if it gets no answer.
     */
    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        Log.dev(TAG, "query $uri, caller $callingPackage")
        val entry = entryFor(uri) ?: return null
        val columns =
            projection
                ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val row = arrayOfNulls<Any>(columns.size)
        for (i in columns.indices) {
            row[i] =
                when (columns[i]) {
                    OpenableColumns.DISPLAY_NAME -> uri.lastPathSegment
                    OpenableColumns.SIZE -> entry.size
                    else -> null
                }
        }
        return MatrixCursor(columns).apply { addRow(row) }
    }

    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ): Uri = throw UnsupportedOperationException()

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    private fun entryFor(uri: Uri): Entry? = synchronized(entries) { entries.get(uri) }

    private class Entry(
        val gzipped: ByteArray,
        val size: Long,
    )

    /** Shared constants and helpers for BlobProvider. */
    companion object {
        private const val TAG = "BlobProvider"

        /**
         * Largest uncompressed snapshot accepted for in-memory sharing.
         * Keeps export memory bounded on huge logs.
         */
        internal const val MAX_UNCOMPRESSED_BYTES = 128L shl 20

        /**
         * Largest compressed snapshot accepted into the 40 MiB cache so a single
         * entry can never evict itself immediately upon insertion.
         */
        internal const val MAX_COMPRESSED_BYTES = 32 shl 20

        /**
         * Must match `android:authorities` in the manifest. Derived from the applicationId rather
         * than from this class's name, which is what the app being replaced used - there the two
         * happened to coincide, and here they do not.
         */
        private val AUTHORITY = BuildConfig.APPLICATION_ID + ".BlobProvider"

        private val entries =
            object : LruCache<Uri, Entry>(40 shl 20) {
                override fun sizeOf(
                    key: Uri,
                    value: Entry,
                ): Int = value.gzipped.size
            }

        /**
         * Registers whatever [write] produces under a Uri named [blobName] and returns that Uri.
         * Compressed as it is written, so the uncompressed log never exists as one array.
         * Throws [IOException] if the export exceeds [maxUncompressedBytes] or [maxCompressedBytes].
         */
        @Throws(IOException::class)
        fun getUri(
            blobName: String,
            maxUncompressedBytes: Long = MAX_UNCOMPRESSED_BYTES,
            maxCompressedBytes: Int = MAX_COMPRESSED_BYTES,
            write: (OutputStream) -> Unit,
        ): Uri {
            // appendPath, not path: the name is one segment, and it embeds the title -
            // which embeds the user's filter regex. path() would let a '#' start a
            // fragment, a '?' a query and a '/' extra segments, so the Uri the share
            // target hands back would no longer key the entry (and the display name
            // would be only the last fragment of the name).
            val uri =
                Uri
                    .Builder()
                    .scheme(ContentResolver.SCHEME_CONTENT)
                    .authority(AUTHORITY)
                    .appendPath(blobName)
                    .build()

            val compressed = ByteArrayOutputStream()
            val boundedCompressed =
                object : OutputStream() {
                    override fun write(b: Int) {
                        if (compressed.size() + 1 > maxCompressedBytes) {
                            throw IOException("Shared log exceeds compressed cap of $maxCompressedBytes bytes")
                        }
                        compressed.write(b)
                    }

                    override fun write(
                        b: ByteArray,
                        off: Int,
                        len: Int,
                    ) {
                        if (compressed.size() + len > maxCompressedBytes) {
                            throw IOException("Shared log exceeds compressed cap of $maxCompressedBytes bytes")
                        }
                        compressed.write(b, off, len)
                    }
                }
            var size = 0L
            GZIPOutputStream(boundedCompressed).use { gzip ->
                write(
                    object : FilterOutputStream(gzip) {
                        override fun write(b: Int) {
                            size++
                            if (size > maxUncompressedBytes) {
                                throw IOException(
                                    "Shared log exceeds uncompressed cap of $maxUncompressedBytes bytes",
                                )
                            }
                            out.write(b)
                        }

                        override fun write(
                            b: ByteArray,
                            off: Int,
                            len: Int,
                        ) {
                            size += len
                            if (size > maxUncompressedBytes) {
                                throw IOException(
                                    "Shared log exceeds uncompressed cap of $maxUncompressedBytes bytes",
                                )
                            }
                            out.write(b, off, len)
                        }
                    },
                )
            }

            synchronized(entries) { entries.put(uri, Entry(compressed.toByteArray(), size)) }
            return uri
        }
    }
}
