package com.tapandpass

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tapandpass.nfc.NfcLauncher
import com.tapandpass.ui.AppScreen
import com.tapandpass.ui.AppTheme

/** The full app: opened only from its icon. While it is visible, another phone can read this one by touching it. */
class MainActivity : ScreenActivity() {
    override val screen = Screen.FULL
    private val nfc by lazy { NfcLauncher(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val actions = ScreenActions()
        setContent {
            val state by controller.state.collectAsStateWithLifecycle()
            val choices by options.state.collectAsStateWithLifecycle()
            AppTheme { AppScreen(state, missing, actions, choices) }
        }
    }

    override fun onResume() {
        super.onResume()
        nfc.resume()
    }

    override fun onPause() {
        nfc.pause()
        super.onPause()
    }

    override fun onStop() {
        nfc.stop()
        super.onStop()
    }

    override fun onNfcChanged() = nfc.resume()

    override fun handle(intent: Intent) {
        nfc.read(intent)?.let(controller::onPeerTag)
    }
}
