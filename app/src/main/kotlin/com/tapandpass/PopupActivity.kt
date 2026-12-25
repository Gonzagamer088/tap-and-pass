package com.tapandpass

import android.content.Intent
import android.nfc.NfcAdapter
import android.os.Bundle
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.tapandpass.core.Phase
import com.tapandpass.nfc.NfcLauncher
import com.tapandpass.ui.AppTheme
import com.tapandpass.ui.PopupScreen
import kotlinx.coroutines.launch

/**
 * Card shown on top of the current app. It appears when touching a phone that has Tap and Pass open, when
 * sharing files from another app and when tapping a transfer's notification.
 */
class PopupActivity : ScreenActivity() {
    private val nfc by lazy { NfcLauncher(this) }
    /** Opened through "Share": this is the phone that waits to be touched. */
    private var sharing by mutableStateOf(false)
    private var resumed = false
    /** Hidden at the person's request while the transfer goes on. */
    private var hidden = false

    override val screen get() = if (sharing) Screen.SHARE else Screen.POPUP

    override fun onCreate(savedInstanceState: Bundle?) {
        sharing = savedInstanceState?.getBoolean(SHARING) ?: false
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this) { leave() }
        val actions = object : ScreenActions() {
            override fun reject() = leave()
            override fun dismiss() = leave()
            override fun disconnect() = leave()
        }
        setContent {
            val state by controller.state.collectAsStateWithLifecycle()
            val choices by options.state.collectAsStateWithLifecycle()
            AppTheme { PopupScreen(state, missing, actions, sharing, choices, ::leave) }
        }
        lifecycleScope.launch {
            controller.state.collect { if (hidden && !it.phase.isActive) finishAndRemoveTask() }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(SHARING, sharing)
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        hidden = false
        super.onStart()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        nfc.resume(readable = sharing)
    }

    override fun onPause() {
        resumed = false
        nfc.pause()
        super.onPause()
    }

    override fun onStop() {
        nfc.stop()
        super.onStop()
    }

    override fun onNfcChanged() { if (resumed) nfc.resume(readable = sharing) }

    override fun handle(intent: Intent) {
        when (intent.action) {
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                if (!sharing) {
                    controller.setVisible(Screen.POPUP, false)
                    sharing = true
                    // If the card was already visible there will be no other onStart.
                    if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) controller.setVisible(Screen.SHARE, true)
                }
                addShared(intent)
            }
            NfcAdapter.ACTION_NDEF_DISCOVERED, NfcAdapter.ACTION_TECH_DISCOVERED, NfcAdapter.ACTION_TAG_DISCOVERED -> {
                val tag = nfc.read(intent)
                val payload = NfcLauncher.payload(intent)
                when {
                    tag != null -> controller.onPeerTag(tag)
                    sharing || payload == null -> Unit
                    payload.isEmpty() -> controller.onPeerBusy()
                    else -> controller.showNotice(Notice.DifferentVersion)
                }
            }
            // From the notification: the connection may have just ended.
            else -> controller.state.value.let {
                if (!sharing && it.connection == Connection.Waiting && it.phase == Phase.Idle) controller.showNotice(Notice.NotConnected)
            }
        }
    }

    private fun leave() {
        if (controller.state.value.phase.isActive) {
            // Not finished: Android would revoke the permission to read the shared files.
            hidden = true
            moveTaskToBack(true)
        } else {
            controller.leave()
            finishAndRemoveTask()
        }
    }

    private companion object {
        const val SHARING = "sharing"
    }
}
