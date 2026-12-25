package com.tapandpass

import android.app.DownloadManager
import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.net.Uri
import android.nfc.NfcAdapter
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.tapandpass.core.OutgoingFile
import com.tapandpass.storage.PickedFiles
import com.tapandpass.ui.Actions
import kotlin.concurrent.thread

/** Permissions, file picker and actions shared by the full app and the card. */
abstract class ScreenActivity : ComponentActivity() {
    protected abstract val screen: Screen
    protected var missing by mutableStateOf<Missing?>(null)
        private set
    private var askedPermissions = false

    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        // Keeps them readable even if Android recreates the screen when opening it over NFC.
        uris.forEach { runCatching { contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
        addFiles(uris)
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
        Intent.ACTION_SEND -> addFiles(listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)))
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

    private fun open(action: String, data: Uri? = null) {
        try {
            startActivity(Intent(action, data))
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
        override fun openDownloads() = open(DownloadManager.ACTION_VIEW_DOWNLOADS)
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
}
