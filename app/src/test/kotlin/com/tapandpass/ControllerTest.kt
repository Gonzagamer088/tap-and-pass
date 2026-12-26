package com.tapandpass

import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import com.tapandpass.core.FileInfo
import com.tapandpass.core.FileSink
import com.tapandpass.core.HostSession
import com.tapandpass.core.IncomingFile
import com.tapandpass.core.Link
import com.tapandpass.core.NdefMessageBuilder
import com.tapandpass.core.OutgoingFile
import com.tapandpass.core.Phase
import com.tapandpass.core.Result
import com.tapandpass.core.TagInfo
import com.tapandpass.nfc.NfcLauncher
import com.tapandpass.storage.PickedFiles
import com.tapandpass.storage.TextSink
import com.tapandpass.transport.Connector
import com.tapandpass.transport.Listener
import com.tapandpass.transport.Transport
import com.tapandpass.ui.Texts
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Two complete controllers joined by local sockets instead of Bluetooth. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ControllerTest {
    private class SocketLink(val s: Socket) : Link {
        override val input = s.getInputStream()
        override val output = s.getOutputStream()
        override fun close() = s.close()
    }

    private class LocalTransport(val reachable: Boolean = true) : Transport {
        override fun listen() = object : Listener {
            val server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
            override val psm = server.localPort
            override fun announce(sessionId: ByteArray, onResult: (Boolean) -> Unit) = onResult(true)
            override fun accept(): Link = SocketLink(server.accept())
            override fun close() = server.close()
        }
        override fun connector(tag: TagInfo) = object : Connector {
            override fun connect(): Link {
                if (!reachable) throw IOException()
                return SocketLink(Socket(InetAddress.getLoopbackAddress(), tag.psm))
            }
            override fun close() = Unit
        }
    }

    private class Phone(name: String, transport: Transport = LocalTransport()) {
        val saved = CopyOnWriteArrayList<String>()
        val c: TransferController = TransferController("com.tapandpass", { name }, transport, TextSink(object : FileSink {
            override fun hasRoom(files: List<FileInfo>) = true
            override fun create(index: Int, info: FileInfo) = object : IncomingFile {
                val out = ByteArrayOutputStream()
                override fun write(data: ByteArray, offset: Int, size: Int) = out.write(data, offset, size)
                override fun commit() { saved += info.name }
                override fun abort() = Unit
            }
        }) { onText(it) }, { null }, {})
        private fun onText(text: String) = c.onText(text)
        val connected get() = c.state.value.connection is Connection.Connected
        fun open() { c.setReady(true); c.setVisible(Screen.FULL, true) }
        fun tag(): TagInfo {
            waitUntil { c.tagMessage != null }
            return NfcLauncher.parse(launchIntent(c.tagMessage!!))!!
        }
    }

    private val phones = mutableListOf<Phone>()
    private fun phone(name: String, t: Transport = LocalTransport()) = Phone(name, t).also { phones += it }
    @After fun tearDown() = phones.forEach { it.c.setVisible(Screen.FULL, false); it.c.disconnect() }

    private fun file(name: String) = OutgoingFile(FileInfo(name, 3, "")) { ByteArrayInputStream(ByteArray(3)) }

    @Test fun `the NDEF message is valid for Android and opens this app`() {
        val bytes = NdefMessageBuilder.build(HostSession(200).tag, "com.tapandpass")
        val m = NdefMessage(bytes)
        assertEquals(NdefMessageBuilder.MIME_TYPE, m.records[0].toMimeType())
        assertEquals("android.com:pkg", String(m.records[1].type)); assertEquals("com.tapandpass", String(m.records[1].payload))
        val context = RuntimeEnvironment.getApplication()
        val found = context.packageManager.resolveActivity(launchIntent(bytes).setPackage(context.packageName), 0)
        assertEquals("com.tapandpass.PopupActivity", found?.activityInfo?.name)
        val own = context.packageManager.queryIntentActivities(launchIntent(bytes).setPackage(context.packageName), 0)
        assertEquals("a single option: Android does not ask", 1, own.size)
    }

    @Test fun `the card connects without being readable, and rejecting notifies and disconnects`() {
        val a = phone("Ana"); val b = phone("Luis")
        a.c.select(listOf(file("photo.jpg"))); a.open()
        b.c.setReady(true); b.c.setVisible(Screen.POPUP, true); b.c.onPeerTag(a.tag())
        assertNull(b.c.tagMessage)
        waitUntil { b.c.state.value.phase is Phase.Incoming }
        b.c.leave(); b.c.setVisible(Screen.POPUP, false)
        waitUntil { !a.connected && !b.connected }
        assertEquals(Result.Rejected, (a.c.state.value.phase as Phase.Finished).result)
        assertTrue(b.saved.isEmpty())
    }

    @Test fun `closing the card without an offer disconnects`() {
        val a = phone("Ana"); val b = phone("Luis")
        a.open(); b.c.setReady(true); b.c.setVisible(Screen.POPUP, true); b.c.onPeerTag(a.tag())
        waitUntil { a.connected && b.connected }
        b.c.leave()
        waitUntil { !a.connected && !b.connected && a.c.tagMessage != null }
        assertNull(b.c.state.value.notice)
    }

    @Test fun `a foreign tag is ignored`() {
        assertNull(NfcLauncher.parse(launchIntent(NdefMessage(android.nfc.NdefRecord.createUri("https://example.com")).toByteArray())))
        assertNull(NfcLauncher.parse(Intent(NfcAdapter.ACTION_NDEF_DISCOVERED)))
    }

    @Test fun `the touched phone sees the offer and nothing is saved before accepting`() {
        val a = phone("Ana"); val b = phone("Luis")
        a.c.select(listOf(file("photo.jpg"))); a.open()
        val tag = a.tag()
        b.c.onPeerTag(tag); b.open()
        waitUntil { b.c.state.value.phase is Phase.Incoming }
        assertEquals((a.c.state.value.connection as Connection.Connected).code, (b.c.state.value.connection as Connection.Connected).code)
        assertNull("connected: no longer readable", a.c.tagMessage)
        Thread.sleep(200); assertTrue(b.saved.isEmpty())
        b.c.accept()
        waitUntil { (a.c.state.value.phase as? Phase.Finished)?.result == Result.Success }
        assertEquals(listOf("photo.jpg"), b.saved.toList()); assertTrue(a.c.state.value.selected.isEmpty())
        // All sent: the connection ends by itself, the result stays visible and they do not join again.
        waitUntil { !a.connected && !b.connected }
        for (p in listOf(a, b)) {
            assertEquals(Result.Success, (p.c.state.value.phase as Phase.Finished).result)
            assertNull(p.c.state.value.notice); assertNull(p.c.tagMessage)
            p.c.dismissResult()
        }
        waitUntil { a.c.tagMessage != null && b.c.tagMessage != null }
    }

    @Test fun `the folders chosen for one offer are forgotten in the next`() {
        val a = phone("Ana"); val b = phone("Luis")
        val folder = Folder(android.net.Uri.EMPTY, "Photos")
        b.c.saveTo(0, folder)
        a.c.select(listOf(file("a.jpg"))); a.open(); val tag = a.tag(); b.c.onPeerTag(tag); b.open()
        waitUntil { b.c.state.value.phase is Phase.Incoming }
        assertTrue("nothing was on offer yet", b.c.state.value.destinations.isEmpty())
        b.c.saveTo(0, folder); b.c.onSaved(folder)
        waitUntil { b.c.state.value.destinations == mapOf(0 to folder) }
        b.c.reject()
        waitUntil { a.c.state.value.phase is Phase.Finished }
        a.c.dismissResult(); a.c.send()
        waitUntil { b.c.state.value.phase is Phase.Incoming && b.c.state.value.destinations.isEmpty() && b.c.state.value.saved.isEmpty() }
    }

    @Test fun `a link arrives as text and is not saved`() {
        val a = phone("Ana"); val b = phone("Luis")
        val link = "Café: https://example.com/a?b=1"
        a.c.select(listOf(PickedFiles.text(link), file("photo.jpg"))); a.open(); val tag = a.tag(); b.c.onPeerTag(tag); b.open()
        waitUntil { b.c.state.value.phase is Phase.Incoming }
        assertTrue(b.c.state.value.texts.isEmpty())
        b.c.accept()
        waitUntil { (b.c.state.value.phase as? Phase.Finished)?.result == Result.Success }
        assertEquals(listOf(link), b.c.state.value.texts); assertEquals(listOf("photo.jpg"), b.saved.toList())
        assertEquals("https://example.com/a?b=1", Texts.link(link))
        assertNull("only web addresses can be opened", Texts.link("javascript:alert(1) file:///sdcard/a intent://b"))
        assertFalse("too long to show: goes as a file", PickedFiles.text("a".repeat(70_000)).info.isText)
    }

    @Test fun `if both have files the connection lasts until both are sent`() {
        val a = phone("Ana"); val b = phone("Luis")
        a.c.select(listOf(file("a.jpg"))); b.c.select(listOf(file("b.jpg")))
        a.open(); val tag = a.tag(); b.c.onPeerTag(tag); b.open()
        // The offers cross: either of them may arrive first.
        waitUntil { listOf(a, b).any { it.c.state.value.phase is Phase.Incoming } }
        Thread.sleep(200) // lets the crossing settle
        val first = listOf(a, b).single { it.c.state.value.phase is Phase.Incoming }
        val second = if (first === a) b else a
        first.c.accept()
        waitUntil { second.c.state.value.phase is Phase.Incoming }
        Thread.sleep(2_000); assertTrue("waits for the reply", a.connected && b.connected)
        second.c.accept()
        waitUntil { !a.connected && !b.connected }
        assertEquals(listOf("a.jpg"), b.saved.toList()); assertEquals(listOf("b.jpg"), a.saved.toList())
    }

    @Test fun `sharing from the card makes it readable and cancelling forgets the files`() {
        val a = phone("Ana")
        a.c.select(listOf(file("a.jpg"))); a.c.setReady(true); a.c.setVisible(Screen.SHARE, true); a.tag()
        a.c.leave(); a.c.setVisible(Screen.SHARE, false)
        waitUntil { a.c.state.value.selected.isEmpty() && a.c.tagMessage == null }
    }

    @Test fun `without permissions the touch waits`() {
        val a = phone("Ana"); val b = phone("Luis")
        a.open(); b.c.setVisible(Screen.FULL, true); b.c.onPeerTag(a.tag())
        Thread.sleep(300); assertFalse(b.connected)
        b.c.setReady(true)
        waitUntil { a.connected && b.connected }
    }

    @Test fun `both read each other at once and a single connection remains`() {
        repeat(60) {
            val a = phone("Ana"); val b = phone("Luis")
            a.open(); b.open()
            val ta = a.tag(); val tb = b.tag()
            a.c.onPeerTag(tb); b.c.onPeerTag(ta)
            waitUntil { a.connected && b.connected }
            Thread.sleep(50)
            assertTrue(a.connected && b.connected)
            assertEquals((a.c.state.value.connection as Connection.Connected).code, (b.c.state.value.connection as Connection.Connected).code)
        }
    }

    @Test fun `a hidden app is not readable`() {
        val a = phone("Ana"); a.open(); a.tag()
        a.c.setVisible(Screen.FULL, false); assertNull(a.c.tagMessage)
        Thread.sleep(100); assertNull(a.c.tagMessage)
    }

    @Test fun `a failed connection is reported and it waits again`() {
        val a = phone("Ana"); val b = phone("Luis", LocalTransport(reachable = false))
        a.open(); b.open(); b.c.onPeerTag(a.tag())
        waitUntil { b.c.state.value.notice != null && b.c.tagMessage != null }
        assertEquals(Connection.Waiting, b.c.state.value.connection)
        assertEquals("connecting: IOException", b.c.state.value.problem)
    }

    private companion object {
        fun launchIntent(ndef: ByteArray): Intent = Intent(NfcAdapter.ACTION_NDEF_DISCOVERED)
            .setType(NdefMessageBuilder.MIME_TYPE)
            .putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, arrayOf(NdefMessage(ndef)))

        fun waitUntil(condition: () -> Boolean) {
            val end = System.nanoTime() + 10_000_000_000
            while (!condition()) { check(System.nanoTime() < end) { "Timed out" }; Thread.sleep(5) }
        }
    }
}
