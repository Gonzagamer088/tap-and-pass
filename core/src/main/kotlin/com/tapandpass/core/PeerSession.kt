package com.tapandpass.core

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class OutgoingFile(val info: FileInfo, val open: () -> InputStream)

interface IncomingFile {
    fun write(data: ByteArray, offset: Int, size: Int)
    fun commit()
    fun abort()
}

interface FileSink {
    fun hasRoom(files: List<FileInfo>): Boolean
    /** [index]: position of the file in the offer. */
    fun create(index: Int, info: FileInfo): IncomingFile
}

/** Wi-Fi link for a single transfer. [close] must unblock any call in progress. */
interface WifiLink : Closeable {
    /** Creates the network and returns how to join it. */
    fun host(): WifiCredentials
    /** Waits for a phone to join. */
    fun accept(timeoutMillis: Int): Link
    /** Joins the network created by the other phone. */
    fun join(credentials: WifiCredentials): Link
}

sealed interface Phase {
    data object Idle : Phase
    data class Offering(val files: List<FileInfo>) : Phase
    data class Incoming(val files: List<FileInfo>) : Phase
    data class Preparing(val outgoing: Boolean) : Phase
    data class Transferring(
        val outgoing: Boolean, val fileName: String, val fileNumber: Int, val fileCount: Int,
        val bytes: Long, val totalBytes: Long, val bytesPerSecond: Long, val overWifi: Boolean,
    ) : Phase
    data class Finished(val outgoing: Boolean, val files: List<FileInfo>, val result: Result) : Phase
    data object Closed : Phase
}

sealed interface Result {
    data object Success : Result
    data object Rejected : Result
    data class Failed(val reason: FailReason, val byPeer: Boolean) : Result
}

/**
 * Conversation with the other phone. Either side can offer files, one offer at a time.
 * Files are only written after calling [accept].
 */
class PeerSession(
    private val peer: Established,
    private val sink: FileSink,
    private val wifiFactory: () -> WifiLink?,
    private val onPhase: (Phase) -> Unit,
) : Closeable {
    private class Transfer(val id: Long, val outgoing: Boolean, val files: List<FileInfo>, val sources: List<OutgoingFile>) {
        val total = files.sumOf { it.size }
        var wifiOffered = false
        var accepted = false
        @Volatile var done = false
        val signals = LinkedBlockingQueue<Message>()
        @Volatile var wifi: WifiLink? = null
        @Volatile var overWifi = false

        val receiveLock = Any()
        var nextFile = 0
        var incoming: IncomingFile? = null
        var remaining = 0L
        val digest: MessageDigest = MessageDigest.getInstance("SHA-256")

        var bytes = 0L
        var markTime = System.nanoTime()
        var markBytes = 0L
        var speed = 0L
    }

    private val channel = peer.channel
    private val lock = Any()
    private var current: Transfer? = null
    private var closed = false
    private val outbox = Executors.newSingleThreadExecutor { Thread(it, "typ-control").apply { isDaemon = true } }

    fun start() {
        onPhase(Phase.Idle)
        thread(name = "typ-reader", isDaemon = true) {
            try {
                while (true) handle(Message.decode(channel.read()))
            } catch (_: Exception) {
                // Broken link or invalid message: either way the session cannot go on.
            }
            close()
        }
    }

    /** Returns false if something is already under way. */
    fun offer(files: List<OutgoingFile>, allowWifi: Boolean): Boolean {
        require(files.size in 1..Message.MAX_FILES)
        val infos = files.map { it.info.copy(name = FileNames.sanitize(it.info.name), mime = it.info.mime.take(100)) }
        val t = Transfer(Crypto.randomBytes(8).fold(0L) { a, b -> (a shl 8) or (b.toLong() and 0xFF) }, true, infos, files)
        t.wifiOffered = allowWifi
        synchronized(lock) {
            if (closed || current != null) return false
            current = t
            onPhase(Phase.Offering(infos))
        }
        send(Message.Offer(t.id, t.wifiOffered, infos))
        return true
    }

    fun accept(allowWifi: Boolean) {
        val t = synchronized(lock) {
            val t = current?.takeIf { !it.outgoing && !it.accepted } ?: return
            t.accepted = true
            onPhase(Phase.Preparing(outgoing = false))
            t
        }
        worker(t) {
            if (!sink.hasRoom(t.files)) return@worker fail(t, FailReason.NO_SPACE)
            val wifi = t.wifiOffered && allowWifi
            channel.write(Message.encode(Message.Accept(t.id, wifi)))
            val data = (if (wifi) negotiateWifi(t) else null) ?: return@worker
            while (!t.done) receive(t, Message.decode(data.read()))
        }
    }

    fun reject() {
        val t = synchronized(lock) {
            val t = current?.takeIf { !it.outgoing && !it.accepted } ?: return
            t.done = true
            current = null
            onPhase(Phase.Idle)
            t
        }
        send(Message.Reject(t.id, FailReason.CANCELLED))
    }

    fun cancel() {
        synchronized(lock) { current }?.let { fail(it, FailReason.CANCELLED) }
    }

    /** Goes back to the connected screen after seeing the result. */
    fun dismissResult() = synchronized(lock) { if (!closed && current == null) onPhase(Phase.Idle) }

    override fun close() {
        val t = synchronized(lock) {
            if (closed) return
            closed = true
            current.also { current = null; it?.done = true }
        }
        t?.let(::release)
        outbox.shutdown()
        runCatching { channel.close() }
        synchronized(lock) { onPhase(Phase.Closed) }
    }

    // --- Messages received on the control channel ---

    private fun handle(m: Message) {
        if (m is Message.Offer) return onOffer(m)
        val t = synchronized(lock) { current?.takeIf { it.id == m.id } }
        if (t == null) {
            // Reply to an offer we already withdrew: the other side must not be left waiting.
            if (m is Message.Accept) send(Message.Cancel(m.id, FailReason.CANCELLED))
            return
        }
        when (m) {
            is Message.Accept -> onAccept(t, m)
            is Message.Reject -> if (t.outgoing) {
                finish(t, if (m.reason == FailReason.CANCELLED) Result.Rejected else Result.Failed(m.reason, true))
            }
            is Message.Cancel -> finish(t, Result.Failed(m.reason, true))
            is Message.Wifi, is Message.WifiResult -> t.signals.put(m)
            is Message.Done -> if (t.outgoing) finish(t, Result.Success)
            else -> receive(t, m)
        }
    }

    private fun onOffer(m: Message.Offer) {
        val busy = synchronized(lock) {
            val c = current
            if (c != null && c.outgoing && !c.accepted) {
                // Crossed offers: the host's wins. The other side applies the same rule and withdraws its own.
                if (peer.isHost) return
                c.done = true
                current = null
            }
            if (current == null && !closed) {
                current = Transfer(m.id, false, m.files, emptyList()).apply { wifiOffered = m.wifi }
                onPhase(Phase.Incoming(m.files))
                false
            } else true
        }
        if (busy) send(Message.Reject(m.id, FailReason.BUSY))
    }

    private fun onAccept(t: Transfer, m: Message.Accept) {
        synchronized(lock) {
            if (!t.outgoing || t.accepted || t.done) return
            t.accepted = true
            onPhase(Phase.Preparing(outgoing = true))
        }
        worker(t) {
            val wifi = if (t.wifiOffered && m.wifi) negotiateWifi(t) else null
            if (!t.done) sendFiles(t, wifi ?: channel, if (wifi != null) WIFI_CHUNK else BLUETOOTH_CHUNK)
        }
    }

    // --- Sending ---

    private fun sendFiles(t: Transfer, out: SecureChannel, chunk: Int) {
        val buffer = ByteArray(chunk)
        t.files.forEachIndexed { index, info ->
            t.digest.reset()
            out.write(Message.encode(Message.FileStart(t.id, index)))
            progress(t, index, 0, force = true)
            try {
                t.sources[index].open()
            } catch (_: Exception) {
                return fail(t, FailReason.SOURCE)
            }.use { input ->
                var left = info.size
                while (true) {
                    if (t.done) return
                    // Tries to read one extra byte to detect that the file has grown.
                    val n = try {
                        input.read(buffer, 0, if (left == 0L) 1 else minOf(chunk.toLong(), left).toInt())
                    } catch (_: Exception) {
                        return fail(t, FailReason.SOURCE)
                    }
                    if (n < 0) break
                    left -= n
                    if (left < 0) return fail(t, FailReason.SOURCE)
                    t.digest.update(buffer, 0, n)
                    out.write(Message.data(t.id, buffer, n))
                    progress(t, index, n)
                }
                if (left != 0L) return fail(t, FailReason.SOURCE)
            }
            out.write(Message.encode(Message.FileEnd(t.id, t.digest.digest())))
        }
    }

    // --- Receiving ---

    private fun receive(t: Transfer, m: Message) {
        var complete = false
        val problem: FailReason? = synchronized(t.receiveLock) {
            if (t.done) return
            if (t.outgoing || !t.accepted || m.id != t.id) return@synchronized FailReason.PROTOCOL
            try {
                when (m) {
                    is Message.FileStart -> {
                        if (t.incoming != null || m.index != t.nextFile || m.index >= t.files.size) return@synchronized FailReason.PROTOCOL
                        t.nextFile++
                        t.remaining = t.files[m.index].size
                        t.digest.reset()
                        t.incoming = sink.create(m.index, t.files[m.index])
                        progress(t, m.index, 0, force = true)
                    }
                    is Message.Data -> {
                        val file = t.incoming ?: return@synchronized FailReason.PROTOCOL
                        val n = m.frame.size - Message.DATA_HEADER
                        if (n > t.remaining) return@synchronized FailReason.PROTOCOL
                        t.remaining -= n
                        t.digest.update(m.frame, Message.DATA_HEADER, n)
                        file.write(m.frame, Message.DATA_HEADER, n)
                        progress(t, t.nextFile - 1, n)
                    }
                    is Message.FileEnd -> {
                        val file = t.incoming ?: return@synchronized FailReason.PROTOCOL
                        if (t.remaining != 0L || !MessageDigest.isEqual(m.sha256, t.digest.digest())) return@synchronized FailReason.CORRUPT
                        file.commit()
                        t.incoming = null
                        complete = t.nextFile == t.files.size
                    }
                    else -> return@synchronized FailReason.PROTOCOL
                }
                null
            } catch (_: Exception) {
                FailReason.STORAGE
            }
        }
        if (problem != null) return fail(t, problem)
        if (complete) {
            send(Message.Done(t.id))
            finish(t, Result.Success)
        }
    }

    // --- Wi-Fi Direct ---

    /**
     * The host creates the network and the other joins. The joining side decides: if it says it works,
     * both use Wi-Fi; if not, both stay on Bluetooth. Returns null to stay on Bluetooth.
     */
    private fun negotiateWifi(t: Transfer): SecureChannel? {
        val wifi = runCatching(wifiFactory).getOrNull()
        t.wifi = wifi
        if (t.done) { wifi?.close(); return null }
        val result = if (peer.isHost) hostWifi(t, wifi) else joinWifi(t, wifi)
        if (result == null) { t.wifi = null; runCatching { wifi?.close() } } else { t.overWifi = true; result.setReadTimeout(DATA_TIMEOUT) }
        return result
    }

    private fun hostWifi(t: Transfer, wifi: WifiLink?): SecureChannel? {
        val credentials = try { wifi?.host() } catch (_: Exception) { null }
        channel.write(Message.encode(Message.Wifi(t.id, credentials)))
        if (wifi == null || credentials == null) return null
        val ready = CompletableFuture<SecureChannel>()
        thread(name = "typ-wifi", isDaemon = true) {
            try {
                while (!ready.isDone) {
                    val link = wifi.accept(JOIN_TIMEOUT)
                    try {
                        link.setReadTimeout(HELLO_TIMEOUT)
                        val data = peer.dataChannel(link, t.id)
                        data.read() // only the other phone can produce this frame
                        data.write(HELLO)
                        ready.complete(data)
                    } catch (_: IOException) {
                        link.close()
                    }
                }
            } catch (e: Exception) {
                ready.completeExceptionally(e)
            }
        }
        val answer = await(t, JOIN_TIMEOUT + 2 * HELLO_TIMEOUT)
        return if (answer is Message.WifiResult && answer.ok) ready.get(5, TimeUnit.SECONDS) else null
    }

    private fun joinWifi(t: Transfer, wifi: WifiLink?): SecureChannel? {
        val credentials = (await(t, HOST_TIMEOUT) as? Message.Wifi)?.credentials ?: return null
        var link: Link? = null
        val data = try {
            link = checkNotNull(wifi).join(credentials)
            link.setReadTimeout(HELLO_TIMEOUT)
            peer.dataChannel(link, t.id).also { it.write(HELLO); it.read() }
        } catch (_: Exception) {
            runCatching { link?.close() }
            null
        }
        channel.write(Message.encode(Message.WifiResult(t.id, data != null)))
        return data
    }

    /** Without a reply there is no telling what the other side decided, so give up instead of guessing. */
    private fun await(t: Transfer, millis: Int): Message {
        val m = t.signals.poll(millis.toLong(), TimeUnit.MILLISECONDS)
        if (m == null || t.done) throw IOException("No reply")
        return m
    }

    // --- State ---

    private fun worker(t: Transfer, block: () -> Unit) {
        thread(name = "typ-data", isDaemon = true) {
            try {
                block()
            } catch (_: Exception) {
                fail(t, FailReason.WIFI_LOST)
            }
        }
    }

    private fun fail(t: Transfer, reason: FailReason) {
        if (finish(t, Result.Failed(reason, false))) send(Message.Cancel(t.id, reason))
    }

    private fun finish(t: Transfer, result: Result): Boolean {
        synchronized(lock) {
            if (current !== t) return false
            current = null
            t.done = true
            onPhase(Phase.Finished(t.outgoing, t.files, result))
        }
        execute { release(t) }
        return true
    }

    private fun release(t: Transfer) {
        t.signals.put(Message.Done(t.id)) // wakes up whoever is waiting for a reply
        runCatching { t.wifi?.close() }
        synchronized(t.receiveLock) {
            runCatching { t.incoming?.abort() }
            t.incoming = null
        }
    }

    private fun progress(t: Transfer, index: Int, added: Int, force: Boolean = false) {
        t.bytes += added
        val now = System.nanoTime()
        val elapsed = now - t.markTime
        if (!force && elapsed < PROGRESS_INTERVAL) return
        if (elapsed >= PROGRESS_INTERVAL) {
            val instant = (t.bytes - t.markBytes) * 1_000_000_000L / elapsed
            t.speed = if (t.speed == 0L) instant else (t.speed * 3 + instant) / 4
            t.markTime = now
            t.markBytes = t.bytes
        }
        synchronized(lock) {
            if (current === t) onPhase(
                Phase.Transferring(t.outgoing, t.files[index].name, index + 1, t.files.size, t.bytes, t.total, t.speed, t.overWifi),
            )
        }
    }

    private fun send(m: Message) = execute {
        try { channel.write(Message.encode(m)) } catch (_: IOException) { close() }
    }

    private fun execute(block: () -> Unit) {
        try { outbox.execute(block) } catch (_: RejectedExecutionException) { /* session closed */ }
    }

    companion object {
        const val MAX_FILES = Message.MAX_FILES
        private const val BLUETOOTH_CHUNK = 16 * 1024
        private const val WIFI_CHUNK = 128 * 1024
        private const val PROGRESS_INTERVAL = 250_000_000L
        private const val HOST_TIMEOUT = 40_000
        private const val JOIN_TIMEOUT = 45_000
        private const val HELLO_TIMEOUT = 10_000
        private const val DATA_TIMEOUT = 30_000
        private val HELLO = byteArrayOf(1)
    }
}
