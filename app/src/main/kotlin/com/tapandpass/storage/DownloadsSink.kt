package com.tapandpass.storage

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import com.tapandpass.core.FileInfo
import com.tapandpass.core.FileSink
import com.tapandpass.core.IncomingFile
import java.io.IOException

/** Saves to Download/TapAndPass. Until it is complete, the file stays hidden from other apps. */
class DownloadsSink(context: Context) : FileSink {
    private val resolver = context.contentResolver

    override fun freeSpace(): Long =
        @Suppress("DEPRECATION") StatFs(Environment.getExternalStorageDirectory().path).availableBytes

    override fun create(info: FileInfo): IncomingFile {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, info.name)
            put(MediaStore.Downloads.MIME_TYPE, mimeFor(info.name))
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("Cannot save")
        val out = try {
            resolver.openOutputStream(uri) ?: throw IOException("Cannot save")
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return object : IncomingFile {
            override fun write(data: ByteArray, offset: Int, size: Int) = out.write(data, offset, size)

            override fun commit() {
                out.close()
                resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            }

            override fun abort() {
                runCatching { out.close() }
                resolver.delete(uri, null, null)
            }
        }
    }

    /** Deduced from the extension: the type declared by the other phone cannot be trusted. */
    private fun mimeFor(name: String) =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

    companion object {
        const val FOLDER = "TapAndPass"
    }
}
