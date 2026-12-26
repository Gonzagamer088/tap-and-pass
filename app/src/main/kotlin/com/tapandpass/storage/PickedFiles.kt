package com.tapandpass.storage

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.tapandpass.core.FileInfo
import com.tapandpass.core.OutgoingFile
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
import java.io.InputStream

object PickedFiles {
    /** Blocking; returns only the ones that can be read. */
    fun load(context: Context, uris: List<Uri>): List<OutgoingFile> =
        uris.distinct().mapNotNull { uri -> runCatching { load(context.contentResolver, uri) }.getOrNull() }

    /** One that is too long to show goes as a normal file. */
    fun text(text: String): OutgoingFile {
        val data = text.toByteArray()
        return OutgoingFile(FileInfo("Text.txt", data.size.toLong(), if (data.size <= FileInfo.MAX_TEXT) FileInfo.TEXT else "text/plain")) {
            ByteArrayInputStream(data)
        }
    }

    private fun load(resolver: ContentResolver, uri: Uri): OutgoingFile? {
        // Another app could "share" a file:// pointing to our private data.
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
        var name: String? = null
        var size = -1L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getColumnIndex(OpenableColumns.DISPLAY_NAME).let { if (it >= 0) name = c.getString(it) }
                c.getColumnIndex(OpenableColumns.SIZE).let { if (it >= 0 && !c.isNull(it)) size = c.getLong(it) }
            }
        }
        fun open(): InputStream = resolver.openInputStream(uri) ?: throw FileNotFoundException(uri.toString())
        // Some providers do not know the size (or report 0): it has to be counted.
        if (size <= 0) size = open().use(::count) else open().close()
        val mime = resolver.getType(uri) ?: "application/octet-stream"
        return OutgoingFile(FileInfo(name ?: uri.lastPathSegment ?: "file", size, mime), ::open)
    }

    private fun count(input: InputStream): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return total
            total += n
        }
    }
}
