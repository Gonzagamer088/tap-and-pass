package com.tapandpass.nfc

import android.app.Activity
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.cardemulation.CardEmulation
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.IntentCompat
import com.tapandpass.core.NdefMessageBuilder
import com.tapandpass.core.TagInfo
import com.tapandpass.core.Type4Tag

/**
 * NFC side of the screen. With the app closed, it is Android that reads the other phone and opens us;
 * with the app visible, this phone can be read and also reads, in case both have it open.
 */
class NfcLauncher(private val activity: Activity) {
    private val adapter: NfcAdapter? = NfcAdapter.getDefaultAdapter(activity)
    private val service = ComponentName(activity, TagEmulationService::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var resumed = false
    private val readAgain = Runnable {
        if (resumed && Build.VERSION.SDK_INT >= 35) runCatching { adapter?.resetDiscoveryTechnology(activity) }
    }

    /** While on screen, what this phone reads comes here. If [readable], the other phone can also read this one. */
    fun resume(readable: Boolean = true) {
        resumed = true
        val nfc = adapter?.takeIf { it.isEnabled } ?: return
        if (readable) {
            if (offering.add(this)) runCatching {
                CardEmulation.getInstance(nfc).registerAidsForService(service, CardEmulation.CATEGORY_OTHER, listOf(Type4Tag.NDEF_AID))
            }
            runCatching { CardEmulation.getInstance(nfc).setPreferredService(activity, service) }
        }
        // Mutable: Android adds the tag's contents to the intent.
        val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val intent = Intent(activity, activity.javaClass).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        runCatching { nfc.enableForegroundDispatch(activity, PendingIntent.getActivity(activity, 0, intent, flags), null, null) }
    }

    fun pause() {
        resumed = false
        handler.removeCallbacks(readAgain)
        val nfc = adapter ?: return
        runCatching { nfc.disableForegroundDispatch(activity) }
        runCatching { CardEmulation.getInstance(nfc).unsetPreferredService(activity) }
        if (Build.VERSION.SDK_INT >= 35) runCatching { nfc.resetDiscoveryTechnology(activity) }
    }

    /** Not in [pause]: Android pauses the screen for a moment on every touch. */
    fun stop() {
        if (!offering.remove(this) || offering.isNotEmpty()) return
        runCatching { CardEmulation.getInstance(adapter).removeAidsForService(service, CardEmulation.CATEGORY_OTHER) }
    }

    /** The other phone's data if [intent] comes from touching one with the app open. */
    fun read(intent: Intent): TagInfo? {
        if (intent.action !in ACTIONS) return null
        parse(intent)?.let { return it }
        // We read something other than the app: almost always, the other phone with the app closed. Let go
        // of it so that it can read us and open.
        IntentCompat.getParcelableExtra(intent, NfcAdapter.EXTRA_TAG, Tag::class.java)?.let { tag ->
            runCatching { adapter?.ignore(tag, 1_000, null, null) }
        }
        if (Build.VERSION.SDK_INT >= 35) {
            // onNewIntent arrives right before onResume: wait until we are in the foreground.
            handler.post {
                if (!resumed) return@post
                runCatching { adapter?.setDiscoveryTechnology(activity, NfcAdapter.FLAG_READER_DISABLE, NfcAdapter.FLAG_LISTEN_KEEP) }
                handler.removeCallbacks(readAgain)
                handler.postDelayed(readAgain, 3_000)
            }
        }
        return null
    }

    companion object {
        private val ACTIONS = setOf(NfcAdapter.ACTION_NDEF_DISCOVERED, NfcAdapter.ACTION_TECH_DISCOVERED, NfcAdapter.ACTION_TAG_DISCOVERED)

        /** Screens that let this phone be read; the app and the card can overlap. */
        private val offering = mutableSetOf<NfcLauncher>()

        fun parse(intent: Intent): TagInfo? = payload(intent)?.let(TagInfo::decode)

        /** What the other phone's app says: empty if it can't connect now, null if it is not the app. */
        fun payload(intent: Intent): ByteArray? {
            val messages = IntentCompat.getParcelableArrayExtra(intent, NfcAdapter.EXTRA_NDEF_MESSAGES, NdefMessage::class.java)
            val record = (messages?.firstOrNull() as? NdefMessage)?.records?.firstOrNull() ?: return null
            if (record.tnf != NdefRecord.TNF_MIME_MEDIA || record.toMimeType() != NdefMessageBuilder.MIME_TYPE) return null
            return record.payload
        }
    }
}
