package com.tapandpass

import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import com.tapandpass.core.FileInfo
import com.tapandpass.storage.FolderSink
import java.io.File
import java.io.FileNotFoundException
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Received files go where the person asked, and the choices survive closing the app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29, 35], application = android.app.Application::class)
class FoldersTest {
    /** Each document id is a path inside [root]. */
    class Disk : DocumentsProvider() {
        override fun onCreate() = true
        override fun queryRoots(projection: Array<String>?) = MatrixCursor(arrayOf())
        override fun queryChildDocuments(parent: String, projection: Array<String>?, sortOrder: String?) = MatrixCursor(arrayOf())
        override fun queryDocument(id: String, projection: Array<String>?) =
            MatrixCursor(arrayOf(Document.COLUMN_DISPLAY_NAME)).apply { addRow(arrayOf(File(root, id).name)) }
        override fun isChildDocument(parent: String, id: String) = id.startsWith(parent)
        override fun createDocument(parent: String, mime: String, name: String): String {
            if (!File(root, parent).isDirectory) throw FileNotFoundException()
            return "$parent/$name".also { File(root, it).createNewFile() }
        }
        override fun deleteDocument(id: String) { File(root, id).delete() }
        override fun openDocument(id: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor =
            ParcelFileDescriptor.open(File(root, id), ParcelFileDescriptor.parseMode(mode))
    }

    @get:Rule val temp = TemporaryFolder()
    private val app = RuntimeEnvironment.getApplication()
    private val saved = mutableListOf<Folder?>()
    private val content = byteArrayOf(1, 2, 3)

    @Before fun setUp() {
        root = temp.root
        Robolectric.buildContentProvider(Disk::class.java).create(ProviderInfo().apply {
            authority = AUTHORITY
            exported = true
            grantUriPermissions = true
            readPermission = android.Manifest.permission.MANAGE_DOCUMENTS
            writePermission = android.Manifest.permission.MANAGE_DOCUMENTS
        })
    }

    private fun folder(name: String) = DocumentsContract.buildTreeDocumentUri(AUTHORITY, name).let { Folder(it, FolderSink.nameOf(app, it)) }
    private fun sink(vararg folders: Folder?) = FolderSink(app, { folders[it] }) { saved += it }

    @Test fun `each file goes to its own folder`() {
        temp.newFolder("Photos"); temp.newFolder("Work")
        val photos = folder("Photos"); val work = folder("Work")
        assertEquals("Photos", photos.name)
        val sink = sink(photos, work)
        for ((i, name) in listOf("a.jpg", "b.pdf").withIndex()) sink.create(i, FileInfo(name, 3, "")).apply { write(content, 0, 3); commit() }
        assertArrayEquals(content, File(root, "Photos/a.jpg").readBytes())
        assertArrayEquals(content, File(root, "Work/b.pdf").readBytes())
        assertEquals(listOf(photos, work), saved)
    }

    @Test fun `an unfinished file is deleted`() {
        temp.newFolder("Photos")
        sink(folder("Photos")).create(0, FileInfo("a.jpg", 3, "")).apply { write(content, 0, 2); abort() }
        assertEquals(0, File(root, "Photos").list()!!.size)
        assertTrue(saved.isEmpty())
    }

    @Test fun `if the folder is gone the file goes to Downloads and it says so`() {
        sink(folder("Gone")).create(0, FileInfo("a.jpg", 3, "")).apply { write(content, 0, 3); commit() }
        assertEquals(listOf<Folder?>(null), saved)
    }

    @Test fun `the choices are kept`() {
        val first = OptionsStore(app, "Pixel")
        assertEquals(Options(name = "Pixel"), first.state.value)
        first.setWelcomed(); first.setName("Ana"); first.setFolder(folder("Photos")); first.setChooseEach(true)
        assertEquals(Options(true, "Ana", folder("Photos"), true), OptionsStore(app, "Pixel").state.value)
        first.setName(" "); first.setFolder(null)
        assertEquals("Pixel", first.deviceName)
        assertEquals(Options(true, "Pixel", null, true), OptionsStore(app, "Pixel").state.value)
    }

    private companion object {
        const val AUTHORITY = "com.tapandpass.disk"
        lateinit var root: File
    }
}
