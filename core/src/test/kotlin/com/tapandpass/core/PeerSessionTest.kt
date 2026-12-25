package com.tapandpass.core

import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class PeerSessionTest {
    private class SocketLink(val socket: Socket, wrap: (OutputStream) -> OutputStream = { it }) : Link {
        override val input: InputStream = socket.getInputStream()
        override val output: OutputStream = wrap(socket.getOutputStream())
        override fun setReadTimeout(millis: Int) { socket.soTimeout = millis }
        override fun close() = socket.close()
    }

    private class MemorySink(var free: Long = Long.MAX_VALUE / 2) : FileSink {
        val saved = CopyOnWriteArrayList<Pair<String, ByteArray>>()
        @Volatile var aborted = 0
        @Volatile var created = 0
        override fun hasRoom(files: List<FileInfo>) = files.sumOf { it.size } <= free
        override fun create(index: Int, info: FileInfo): IncomingFile {
            created++
            return object : IncomingFile {
                val out = ByteArrayOutputStream()
                override fun write(data: ByteArray, offset: Int, size: Int) = out.write(data, offset, size)
                override fun commit() { saved += info.name to out.toByteArray() }
                override fun abort() { aborted++ }
            }
        }
    }

    private class LocalWifi(val brokenHost: Boolean = false, val brokenJoin: Boolean = false) : WifiLink {
        private var server: ServerSocket? = null
        @Volatile var peer: Socket? = null
        override fun host(): WifiCredentials {
            if (brokenHost) throw IOException()
            return ServerSocket(0, 5, InetAddress.getLoopbackAddress()).also { server = it }.let { WifiCredentials("network", "passphrase", it.localPort) }
        }
        override fun accept(timeoutMillis: Int): Link = SocketLink(server!!.accept().also { peer = it })
        override fun join(credentials: WifiCredentials): Link {
            if (brokenJoin) throw IOException()
            return SocketLink(Socket(InetAddress.getLoopbackAddress(), credentials.port).also { peer = it })
        }
        override fun close() { server?.close(); peer?.close() }
    }

    private class Side(est: Established, val sink: MemorySink, wifi: () -> WifiLink?) {
        val phases = CopyOnWriteArrayList<Phase>()
        val session = PeerSession(est, sink, wifi) { phases += it }
        inline fun <reified P : Phase> await(): P {
            val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
            while (System.nanoTime() < end) {
                phases.lastOrNull { it is P }?.let { return it as P }
                Thread.sleep(2)
            }
            throw AssertionError("Never reached ${P::class.simpleName}: ${phases.takeLast(5)}")
        }
        fun result() = await<Phase.Finished>().result
        val usedWifi get() = phases.any { it is Phase.Transferring && it.overWifi }
    }

    private val open = mutableListOf<AutoCloseable>()
    @After fun tearDown() = open.forEach { runCatching { it.close() } }

    private fun links(wrapHost: (OutputStream) -> OutputStream = { it }): Pair<Link, Link> {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { s ->
            val client = Socket(s.inetAddress, s.localPort)
            val host = s.accept()
            open += client; open += host
            return SocketLink(host, wrapHost) to SocketLink(client)
        }
    }

    private fun handshake(
        links: Pair<Link, Link> = links(), session: HostSession = HostSession(1), tag: TagInfo = session.tag,
        own: ByteArray? = null, accept: (ByteArray) -> Boolean = { true },
    ): Pair<Established, Established> {
        val host = CompletableFuture.supplyAsync {
            try { Handshake.host(links.first, session, "Ana", accept) } catch (e: IOException) { links.first.close(); throw e }
        }
        val client = try { Handshake.client(links.second, tag, own, "Luis") } catch (e: IOException) { links.second.close(); throw e }
        return host.get(5, TimeUnit.SECONDS) to client
    }

    private fun pair(hostWifi: () -> WifiLink? = { null }, clientWifi: () -> WifiLink? = { null }, links: Pair<Link, Link> = links()): Pair<Side, Side> {
        val (h, c) = handshake(links)
        return (Side(h, MemorySink(), hostWifi) to Side(c, MemorySink(), clientWifi)).also {
            open += it.first.session; open += it.second.session
            it.first.session.start(); it.second.session.start()
        }
    }

    private fun file(name: String, data: ByteArray, size: Long = data.size.toLong()) =
        OutgoingFile(FileInfo(name, size, "application/octet-stream")) { ByteArrayInputStream(data) }

    private val big = Random(1).nextBytes(21 * 1024 * 1024)

    /** Endless source, to be able to interrupt halfway. */
    private fun endless() = OutgoingFile(FileInfo("video.mp4", 1L shl 40, "video/mp4")) {
        object : InputStream() {
            override fun read() = 0
            override fun read(b: ByteArray, off: Int, len: Int) = len
        }
    }

    @Test fun `the handshake shares name and code`() {
        val (h, c) = handshake()
        assertEquals("Luis", h.peerName); assertEquals("Ana", c.peerName)
        assertEquals(h.code, c.code); assertTrue(h.code.matches(Regex("\\d{4}")))
    }

    @Test fun `whoever does not know the token cannot join`() {
        val s = HostSession(1)
        val fake = TagInfo(s.sessionId, ByteArray(16), 1, s.tag.publicKey)
        assertThrows(IOException::class.java) { handshake(session = s, tag = fake) }
    }

    @Test fun `an expired session cannot join`() {
        assertThrows(IOException::class.java) { handshake(tag = HostSession(1).tag) }
    }

    @Test fun `the tie-break leaves exactly one host`() {
        repeat(50) {
            val a = HostSession(1); val b = HostSession(1)
            assertNotEquals(Handshake.staysHost(a.sessionId, b.sessionId), Handshake.staysHost(b.sessionId, a.sessionId))
        }
        val s = HostSession(1); val own = HostSession(1).sessionId
        handshake(session = s, own = own) { it.contentEquals(own) }
        assertThrows(IOException::class.java) { handshake(session = s, own = own) { false } }
    }

    @Test fun `an altered frame is rejected`() {
        val s = HostSession(1)
        var tamper = false
        val l = links { out ->
            object : FilterOutputStream(out) {
                override fun write(b: ByteArray) { if (tamper) b[b.size - 1] = (b.last().toInt() xor 1).toByte(); out.write(b) }
            }
        }
        val (h, c) = handshake(l, s)
        h.channel.write(byteArrayOf(5)); assertArrayEquals(byteArrayOf(5), c.channel.read())
        tamper = true
        h.channel.write(byteArrayOf(5)); assertThrows(IOException::class.java) { c.channel.read() }
    }

    @Test fun `several files both ways, with an empty one and a malicious name`() {
        val (a, b) = pair()
        val photo = Random(2).nextBytes(100_001)
        assertTrue(a.session.offer(listOf(file("photo.jpg", photo), file("empty.txt", ByteArray(0)), file("../../x.sh", byteArrayOf(1))), true))
        assertEquals(listOf("photo.jpg", "empty.txt", "x.sh"), b.await<Phase.Incoming>().files.map { it.name })
        assertEquals("nothing is written before accepting", 0, b.sink.created)
        b.session.accept(true)
        assertEquals(Result.Success, a.result()); assertEquals(Result.Success, b.result())
        assertEquals(3, b.sink.saved.size); assertArrayEquals(photo, b.sink.saved[0].second)

        a.phases.clear(); b.phases.clear()
        assertTrue(b.session.offer(listOf(file("back.txt", byteArrayOf(7))), true))
        a.await<Phase.Incoming>(); a.session.accept(true)
        assertEquals(Result.Success, b.result()); assertEquals("back.txt", a.sink.saved.single().first)
    }

    @Test fun `large file over wifi, whoever sends it, and twice`() {
        val (a, b) = pair({ LocalWifi() }, { LocalWifi() })
        for ((from, to) in listOf(a to b, b to a, a to b)) {
            a.phases.clear(); b.phases.clear(); to.sink.saved.clear()
            assertTrue(from.session.offer(listOf(file("v.mp4", big)), true))
            to.await<Phase.Incoming>(); to.session.accept(true)
            assertEquals(Result.Success, from.result()); assertEquals(Result.Success, to.result())
            assertTrue(from.usedWifi && to.usedWifi)
            assertArrayEquals(big, to.sink.saved.single().second)
        }
    }

    @Test fun `a small file goes over wifi too`() {
        val (a, b) = pair({ LocalWifi() }, { LocalWifi() })
        a.session.offer(listOf(file("note.txt", byteArrayOf(1, 2))), true)
        b.await<Phase.Incoming>(); b.session.accept(true)
        assertEquals(Result.Success, a.result()); assertEquals(Result.Success, b.result())
        assertTrue(a.usedWifi && b.usedWifi)
        assertArrayEquals(byteArrayOf(1, 2), b.sink.saved.single().second)
    }

    @Test fun `if wifi fails it falls back to bluetooth`() {
        val cases = listOf<Pair<() -> WifiLink?, () -> WifiLink?>>(
            { LocalWifi(brokenHost = true) } to { LocalWifi() },
            { LocalWifi() } to { LocalWifi(brokenJoin = true) },
            { null } to { LocalWifi() },
            { LocalWifi() } to { null },
        )
        for ((hw, cw) in cases) {
            val (a, b) = pair(hw, cw)
            a.session.offer(listOf(file("v.mp4", big)), true)
            b.await<Phase.Incoming>(); b.session.accept(true)
            assertEquals(Result.Success, a.result()); assertEquals(Result.Success, b.result())
            assertFalse(a.usedWifi || b.usedWifi)
            assertArrayEquals(big, b.sink.saved.single().second)
        }
    }

    @Test fun `bluetooth only is respected on both sides`() {
        for ((s, r) in listOf(false to true, true to false)) {
            val (a, b) = pair({ LocalWifi() }, { LocalWifi() })
            a.session.offer(listOf(file("v.mp4", big)), s)
            b.await<Phase.Incoming>(); b.session.accept(r)
            assertEquals(Result.Success, b.result()); assertFalse(b.usedWifi)
        }
    }

    @Test fun `rejecting writes nothing and allows another offer`() {
        val (a, b) = pair()
        a.session.offer(listOf(file("a", byteArrayOf(1))), true)
        b.await<Phase.Incoming>(); b.session.reject()
        assertEquals(Result.Rejected, a.result()); assertEquals(0, b.sink.created)
        assertTrue(a.session.offer(listOf(file("b", byteArrayOf(1))), true))
    }

    @Test fun `cancelling halfway from either side deletes the partial file and keeps the connection`() {
        for (wifi in listOf(false, true)) for (receiverCancels in listOf(false, true)) {
            val (a, b) = pair({ LocalWifi() }, { LocalWifi() })
            a.session.offer(listOf(endless()), wifi)
            b.await<Phase.Incoming>(); b.session.accept(true)
            b.await<Phase.Transferring>(); Thread.sleep(50)
            (if (receiverCancels) b else a).session.cancel()
            val (own, other) = if (receiverCancels) b to a else a to b
            assertEquals(Result.Failed(FailReason.CANCELLED, false), own.result())
            other.result()
            waitUntil { b.sink.aborted == 1 }
            assertTrue(b.sink.saved.isEmpty())
            a.phases.clear(); b.phases.clear()
            assertTrue(a.session.offer(listOf(file("c", byteArrayOf(3))), false))
            b.await<Phase.Incoming>(); b.session.accept(true)
            assertEquals(Result.Success, b.result())
        }
    }

    @Test fun `connection lost halfway`() {
        val l = links()
        val (a, b) = pair(links = l)
        a.session.offer(listOf(endless()), false)
        b.await<Phase.Incoming>(); b.session.accept(true)
        b.await<Phase.Transferring>(); l.first.close()
        a.await<Phase.Closed>(); b.await<Phase.Closed>()
        waitUntil { b.sink.aborted == 1 }
        assertTrue(b.sink.saved.isEmpty())
    }

    @Test fun `wifi lost halfway notifies both`() {
        val w = LocalWifi()
        val (a, b) = pair({ w }, { LocalWifi() })
        a.session.offer(listOf(endless()), true)
        b.await<Phase.Incoming>(); b.session.accept(true)
        waitUntil { b.usedWifi }; w.peer!!.close()
        assertTrue(a.result() is Result.Failed); assertTrue(b.result() is Result.Failed)
        waitUntil { b.sink.aborted == 1 }
    }

    @Test fun `a file that changes size is not accepted as good`() {
        for (declared in listOf(5L, 20L)) {
            val (a, b) = pair()
            a.session.offer(listOf(file("a", ByteArray(10), declared)), false)
            b.await<Phase.Incoming>(); b.session.accept(true)
            assertEquals(Result.Failed(FailReason.SOURCE, false), a.result())
            assertEquals(Result.Failed(FailReason.SOURCE, true), b.result())
            assertTrue(b.sink.saved.isEmpty())
        }
    }

    @Test fun `without space it does not start`() {
        val (a, b) = pair()
        b.sink.free = 5
        a.session.offer(listOf(file("a", ByteArray(10))), false)
        b.await<Phase.Incoming>(); b.session.accept(true)
        assertEquals(Result.Failed(FailReason.NO_SPACE, true), a.result()); assertEquals(0, b.sink.created)
    }

    @Test fun `crossed offers, the host wins`() {
        repeat(30) {
            val (a, b) = pair()
            val t = Thread { b.session.offer(listOf(file("client", byteArrayOf(1))), false) }.apply { start() }
            val hostOffered = a.session.offer(listOf(file("host", byteArrayOf(2))), false)
            t.join()
            val (to, name) = if (hostOffered) b to "host" else a to "client"
            assertEquals(name, to.await<Phase.Incoming>().files.single().name)
            to.session.accept(false)
            assertEquals(Result.Success, to.result())
        }
    }

    @Test fun `data without acceptance is treated as an error`() {
        val (h, c) = handshake()
        val b = Side(c, MemorySink()) { null }.also { it.session.start(); open += it.session }
        h.channel.write(Message.encode(Message.Offer(1, false, listOf(FileInfo("a", 3, "")))))
        b.await<Phase.Incoming>()
        h.channel.write(Message.encode(Message.FileStart(1, 0)))
        assertEquals(Result.Failed(FailReason.PROTOCOL, false), b.result())
        assertEquals(0, b.sink.created)
    }

    private fun waitUntil(condition: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (!condition()) { check(System.nanoTime() < end) { "Timed out" }; Thread.sleep(2) }
    }
}
