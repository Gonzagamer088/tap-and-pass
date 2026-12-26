package com.tapandpass

import android.app.DownloadManager
import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.net.Uri
import android.nfc.NfcAdapter
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import com.tapandpass.core.OutgoingFile
import com.tapandpass.storage.FolderSink
import com.tapandpass.storage.PickedFiles
import com.tapandpass.ui.Actions
import kotlin.concurrent.thread

/** Permissions, file picker and actions shared by the full app and the card. */
abstract class ScreenActivity : ComponentActivity() {
    protected abstract val screen: Screen
    protected var missing by mutableStateOf<Missing?>(null)
        private set
    private var askedPermissions = false

    /** File whose folder is being chosen; null when it is the one in the settings. */
    private var folderFor: Int? = null

    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        // Android limits how many it remembers, and the oldest one could be the folder in the settings.
        if (controller.state.value.selected.isEmpty()) release(Intent.FLAG_GRANT_READ_URI_PERMISSION) { !DocumentsContract.isTreeUri(it) }
        // Keeps them readable even if Android recreates the screen when opening it over NFC.
        uris.forEach { runCatching { contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
        addFiles(uris)
    }
    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) useFolder(uri)
    }
    private val askPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refresh()
        // If Android no longer shows the dialog, the settings screen is the only way left.
        if (missing == Missing.PERMISSIONS && askedPermissions) open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        askedPermissions = true
    }
    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            refresh()
            if (intent.action == NfcAdapter.ACTION_ADAPTER_STATE_CHANGED) onNfcChanged()
        }
    }

    /** A touch or a "Share" that has just arrived; never a repeated one. */
    protected abstract fun handle(intent: Intent)
    protected open fun onNfcChanged() = Unit

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        folderFor = savedInstanceState?.getInt(FOLDER_FOR, -1)?.takeIf { it >= 0 }
        enableEdgeToEdge()
        refresh()
        // Neither rotating the screen nor coming back from Recents repeats the previous touch.
        val replayed = savedInstanceState != null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (!replayed) handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        folderFor?.let { outState.putInt(FOLDER_FOR, it) }
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED)
            addAction(LocationManager.MODE_CHANGED_ACTION)
        }
        ContextCompat.registerReceiver(this, changes, filter, ContextCompat.RECEIVER_EXPORTED)
        controller.setVisible(screen, true)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onStop() {
        unregisterReceiver(changes)
        controller.setVisible(screen, false)
        super.onStop()
    }

    private fun refresh() {
        missing = Requirements.missing(this)
        controller.setReady(missing == null)
    }

    protected fun addShared(intent: Intent) = when (intent.action) {
        Intent.ACTION_SEND -> {
            val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim()
            // Some apps add a caption to the file: the file is what matters.
            if (uri == null && !text.isNullOrEmpty()) controller.select(listOf(PickedFiles.text(text))) else addFiles(listOfNotNull(uri))
        }
        Intent.ACTION_SEND_MULTIPLE -> addFiles(IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty())
        else -> Unit
    }

    private fun addFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val app = applicationContext
        thread(name = "typ-files") {
            val files = PickedFiles.load(app, uris)
            app.controller.select(files)
            val lost = uris.distinct().size - files.size
            if (lost > 0) app.controller.showNotice(Notice.Unreadable(lost))
        }
    }

    private fun chooseFolder(index: Int?) {
        folderFor = index
        try {
            pickFolder.launch(options.state.value.folder?.let { FolderSink.documentOf(it.uri) })
        } catch (_: ActivityNotFoundException) {
            controller.showNotice(Notice.NoPicker)
        }
    }

    private fun useFolder(uri: Uri) {
        runCatching { contentResolver.takePersistableUriPermission(uri, FOLDER_ACCESS) }
        val folder = Folder(uri, FolderSink.nameOf(this, uri))
        folderFor?.let { controller.saveTo(it, folder) } ?: options.setFolder(folder)
        val used = controller.state.value.destinations.values.map { it.uri } + listOfNotNull(uri, options.state.value.folder?.uri)
        release(FOLDER_ACCESS) { DocumentsContract.isTreeUri(it) && it !in used }
    }

    private fun release(access: Int, unused: (Uri) -> Boolean) = contentResolver.persistedUriPermissions.map { it.uri }.filter(unused)
        .forEach { runCatching { contentResolver.releasePersistableUriPermission(it, access) } }

    private fun copy(text: String) = getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(getString(R.string.app_name), text))

    private fun open(action: String, data: Uri? = null, type: String? = null) {
        try {
            startActivity(Intent(action).setDataAndType(data, type))
        } catch (_: ActivityNotFoundException) {
            controller.showNotice(Notice.NoScreen)
        }
    }

    protected open inner class ScreenActions : Actions {
        override fun fix(missing: Missing) = when (missing) {
            Missing.PERMISSIONS -> askPermissions.launch(Requirements.toRequest)
            Missing.NFC_OFF -> open(Settings.ACTION_NFC_SETTINGS)
            Missing.BLUETOOTH_OFF -> open(BluetoothAdapter.ACTION_REQUEST_ENABLE)
            Missing.LOCATION_OFF -> open(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            Missing.NFC_HARDWARE -> Unit
        }
        override fun pick() = try {
            pickFiles.launch(arrayOf("*/*"))
        } catch (_: ActivityNotFoundException) {
            controller.showNotice(Notice.NoPicker)
        }
        override fun openDownloads() {
            val folder = controller.state.value.saved.singleOrNull()
            if (folder == null) open(DownloadManager.ACTION_VIEW_DOWNLOADS)
            else open(Intent.ACTION_VIEW, FolderSink.documentOf(folder.uri), DocumentsContract.Document.MIME_TYPE_DIR)
        }
        override fun pickFolder() = chooseFolder(null)
        override fun pickFolderFor(index: Int) = chooseFolder(index)
        override fun useDownloads() = options.setFolder(null)
        override fun setName(value: String) = options.setName(value)
        override fun setChooseEach(value: Boolean) = options.setChooseEach(value)
        override fun finishWelcome() = options.setWelcomed()
        override fun copyText(text: String) = copy(text)
        override fun openLink(link: String) = open(Intent.ACTION_VIEW, link.toUri())
        override fun copyReport() = copy(Report.build(this@ScreenActivity, controller.state.value))
        override fun shareApp() = startActivity(
            Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, DOWNLOAD), null)
                // Sharing it with this same app would lead nowhere: the other phone does not have it yet.
                .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(this@ScreenActivity, PopupActivity::class.java))),
        )
        override fun unselect(file: OutgoingFile) { controller.unselect(file) }
        override fun setBluetoothOnly(value: Boolean) { controller.setBluetoothOnly(value) }
        override fun send() = controller.send()
        override fun accept() = controller.accept()
        override fun reject() = controller.reject()
        override fun cancel() = controller.cancel()
        override fun dismiss() = controller.dismissResult()
        override fun disconnect() = controller.disconnect()
        override fun clearNotice() { controller.clearNotice() }
    }

    private companion object {
        /** The same address as the code in res/drawable-nodpi/download_code.png. */
        const val DOWNLOAD = "https://github.com/Gonzagamer088/tap-and-pass/releases/latest/download/tap-and-pass.apk"
        const val FOLDER_FOR = "folderFor"
        const val FOLDER_ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
