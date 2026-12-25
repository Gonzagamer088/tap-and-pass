package com.tapandpass

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import com.tapandpass.core.HostSession
import com.tapandpass.core.NdefMessageBuilder
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Starts the real app the way Android does when it reads the other phone over NFC. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29, 35])
class LaunchTest {
    private val app = RuntimeEnvironment.getApplication()

    private fun nfcOn() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_NFC, true)
        shadowOf(NfcAdapter.getDefaultAdapter(app)).setEnabled(true)
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
        shadowOf(app.getSystemService(Context.LOCATION_SERVICE) as LocationManager).setLocationEnabled(true)
    }

    private val touch = Intent(app, PopupActivity::class.java).setAction(NfcAdapter.ACTION_NDEF_DISCOVERED)
        .setType(NdefMessageBuilder.MIME_TYPE)
        .putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, arrayOf(NdefMessage(NdefMessageBuilder.build(HostSession(200).tag, app.packageName))))

    private fun attempted(): Boolean {
        val s = app.controller.state.value
        return s.connection == Connection.Connecting || s.notice != null
    }

    @Test fun `a touch opens the app and starts connecting without tapping anything`() {
        nfcOn()
        shadowOf(app).grantPermissions(*Requirements.toRequest)
        assertNull(Requirements.missing(app))
        val activity = Robolectric.buildActivity(PopupActivity::class.java, touch).setup()
        val end = System.nanoTime() + 5_000_000_000
        while (!attempted()) { assertTrue("did not try to connect", System.nanoTime() < end); Thread.sleep(5) }
        activity.pause().stop().destroy()
    }

    @Test fun `sharing opens the card and makes it readable`() {
        nfcOn()
        shadowOf(app).grantPermissions(*Requirements.toRequest)
        val share = Intent(Intent.ACTION_SEND).setType("image/jpeg").setPackage(app.packageName)
        val targets = app.packageManager.queryIntentActivities(share, 0).map { it.activityInfo.name }
        assertEquals(listOf(PopupActivity::class.java.name), targets)
        val activity = Robolectric.buildActivity(PopupActivity::class.java, share).setup()
        val end = System.nanoTime() + 5_000_000_000
        // Without a real radio the tag never gets published, but it must at least try.
        while (app.controller.state.value.discoverable && app.controller.tagMessage == null) { assertTrue("is not offered", System.nanoTime() < end); Thread.sleep(5) }
        activity.pause().stop().destroy()
    }

    @Test fun `the notification opens the card`() {
        nfcOn()
        shadowOf(app).grantPermissions(*Requirements.toRequest)
        val service = Robolectric.buildService(TransferService::class.java, Intent(app, TransferService::class.java)).create()
        service.get().onStartCommand(Intent(), 0, 1)
        val opened = shadowOf(shadowOf(service.get()).lastForegroundNotification.contentIntent).savedIntent
        assertEquals(PopupActivity::class.java.name, opened.component?.className)
        service.destroy()
        Robolectric.buildActivity(PopupActivity::class.java, opened).setup().pause().stop().destroy()
        assertEquals(Notice.NotConnected, app.controller.state.value.notice)
    }

    @Test fun `the full app starts too`() {
        nfcOn()
        shadowOf(app).grantPermissions(*Requirements.toRequest)
        Robolectric.buildActivity(MainActivity::class.java).setup().pause().stop().destroy()
    }

    @Test fun `without permissions it opens asking for them and does not try to connect`() {
        nfcOn()
        shadowOf(app).denyPermissions(*Requirements.toRequest)
        assertEquals(Missing.PERMISSIONS, Requirements.missing(app))
        val activity = Robolectric.buildActivity(PopupActivity::class.java, touch).setup()
        Thread.sleep(200)
        assertFalse(attempted())
        activity.pause().stop().destroy()
    }
}
