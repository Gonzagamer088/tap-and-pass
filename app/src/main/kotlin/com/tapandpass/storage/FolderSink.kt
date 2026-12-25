package com.tapandpass.storage

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import com.tapandpass.Folder
import com.tapandpass.core.FileInfo
import com.tapandpass.core.FileSink
import com.tapandpass.core.IncomingFile
import java.io.File
import java.io.IOException

/**
 * Saves each file to the folder that [folderFor] gives for its position, or to Downloads if there is none.
 * [onSaved] tells where it really ended up: a folder that is gone must not make the file get lost.
 */
class FolderSink(
    private val context: Context,
    private val folderFor: (Int) -> Folder?,
    private val onSaved: (Folder?) -> Unit,
) : FileSink {
    private val resolver = context.contentResolver
    private val downloads = DownloadsSink(context)

    override fun hasRoom(files: List<FileInfo>): Boolean =
        files.withIndex().groupBy({ volume(folderFor(it.index)) }, { it.value.size }).all { (volume, sizes) ->
            // Cloud folders do not say how much space they have.
            volume == null || StatFs(volume.path).availableBytes >= sizes.sum() + MARGIN
        }

    override fun create(index: Int, info: FileInfo): IncomingFile {
        val folder = folderFor(index)
        val chosen = folder?.let { runCatching { createIn(it, info) }.getOrNull() }
        val file = chosen ?: downloads.create(info)
        return object : IncomingFile by file {
            override fun commit() {
                file.commit()
                onSaved(folder.takeIf { chosen != null })
            }
        }
    }

    private fun createIn(folder: Folder, info: FileInfo): IncomingFile {
        val uri = DocumentsContract.createDocument(resolver, documentOf(folder.uri), DownloadsSink.mimeFor(info.name), info.name)
            ?: throw IOException("Cannot save")
        fun delete() { runCatching { DocumentsContract.deleteDocument(resolver, uri) } }
        val out = try {
            resolver.openOutputStream(uri) ?: throw IOException("Cannot save")
        } catch (e: Exception) {
            delete()
            throw e
        }
        return object : IncomingFile {
            override fun write(data: ByteArray, offset: Int, size: Int) = out.write(data, offset, size)
            override fun commit() = out.close()
            override fun abort() {
                runCatching { out.close() }
                delete()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun volume(folder: Folder?): File? {
        if (folder == null) return Environment.getExternalStorageDirectory()
        if (folder.uri.authority != "com.android.externalstorage.documents") return null
        val id = DocumentsContract.getTreeDocumentId(folder.uri).substringBefore(':')
        if (id == "primary") return Environment.getExternalStorageDirectory()
        if (Build.VERSION.SDK_INT < 30) return null
        return context.getSystemService(StorageManager::class.java).storageVolumes.find { it.uuid == id }?.directory
    }

    companion object {
        private const val MARGIN = 10L * 1024 * 1024

        /** The folder itself, from what the picker returns. */
        fun documentOf(tree: Uri): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

        fun nameOf(context: Context, tree: Uri): String =
            runCatching {
                context.contentResolver.query(documentOf(tree), arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull() ?: DocumentsContract.getTreeDocumentId(tree).substringAfterLast(':').substringAfterLast('/')
    }
}
