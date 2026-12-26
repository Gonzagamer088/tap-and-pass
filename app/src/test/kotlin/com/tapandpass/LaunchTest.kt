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
import com.tapandpass.core.Type4Tag
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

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

    @Test fun `a shared link is ready to send, and a caption does not replace its file`() {
        val share = Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(app.packageName).putExtra(Intent.EXTRA_TEXT, " https://example.com ")
        val activity = Robolectric.buildActivity(PopupActivity::class.java, share).setup()
        val end = System.nanoTime() + 5_000_000_000
        while (app.controller.state.value.selected.isEmpty()) { assertTrue("not selected", System.nanoTime() < end); Thread.sleep(5) }
        val sent = app.controller.state.value.selected.single()
        assertTrue(sent.info.isText)
        assertEquals("https://example.com", sent.open().readBytes().decodeToString())
        app.controller.unselect(sent)
        activity.newIntent(Intent(share).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, android.net.Uri.parse("content://gone/1")))
        Thread.sleep(300)
        assertTrue(app.controller.state.value.selected.none { it.info.isText })
        activity.pause().stop().destroy()
    }

    @Test fun `the report has the phone and the problem but no names`() {
        val report = Report.build(app, AppState(Connection.Connected("Ana's phone", "0427"), problem = "WIFI_LOST, receiving"))
        for (part in listOf(android.os.Build.MODEL, "API ${android.os.Build.VERSION.SDK_INT}", "WIFI_LOST, receiving")) assertTrue(report, part in report)
        assertFalse(report, "Ana" in report)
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

    @Test fun `with the app closed it does not compete with other NFC apps`() {
        val xml = app.resources.getXml(R.xml.apdu_service)
        val aids = mutableListOf<String>()
        while (xml.next() != XmlPullParser.END_DOCUMENT) {
            if (xml.eventType == XmlPullParser.START_TAG && xml.name == "aid-filter") aids += xml.getAttributeValue("http://schemas.android.com/apk/res/android", "name")
        }
        assertEquals(1, aids.size)
        assertNotEquals(Type4Tag.NDEF_AID, aids[0])
    }

    @Test fun `the card keeps the touches while it is visible`() {
        nfcOn()
        shadowOf(app).grantPermissions(*Requirements.toRequest)
        val busy = Intent(touch).putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, arrayOf(NdefMessage(NdefMessageBuilder.busy(app.packageName))))
        val activity = Robolectric.buildActivity(PopupActivity::class.java, busy).setup()
        val nfc = shadowOf(NfcAdapter.getDefaultAdapter(app))
        assertSame(activity.get(), nfc.enabledActivity)
        val end = System.nanoTime() + 5_000_000_000
        while (app.controller.state.value.notice != Notice.ConnectFailed) { assertTrue("does not warn", System.nanoTime() < end); Thread.sleep(5) }
        activity.pause()
        assertSame(activity.get(), nfc.disabledActivity)
        activity.stop().destroy()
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
