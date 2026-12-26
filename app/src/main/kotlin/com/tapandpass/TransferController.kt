package com.tapandpass

import com.tapandpass.core.Established
import com.tapandpass.core.FailReason
import com.tapandpass.core.FileSink
import com.tapandpass.core.Handshake
import com.tapandpass.core.HostSession
import com.tapandpass.core.Link
import com.tapandpass.core.NdefMessageBuilder
import com.tapandpass.core.OutgoingFile
import com.tapandpass.core.PeerSession
import com.tapandpass.core.Phase
import com.tapandpass.core.Result
import com.tapandpass.core.TagInfo
import com.tapandpass.core.WifiLink
import com.tapandpass.transport.Connector
import com.tapandpass.transport.Listener
import com.tapandpass.transport.Transport
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** [readable]: while visible, the other phone can read this one over NFC. */
enum class Screen(val readable: Boolean) { FULL(true), SHARE(true), POPUP(false) }

sealed interface Connection {
    data object Waiting : Connection
    data object Connecting : Connection
    data class Connected(val peerName: String, val code: String) : Connection
}

/** Message for the person; the UI writes it in their language. */
sealed interface Notice {
    data object AlreadyConnected : Notice
    data class TooManyFiles(val max: Int) : Notice
    data object ConnectFailed : Notice
    data object Disconnected : Notice
    data object NotConnected : Notice
    data object DifferentVersion : Notice
    data class Unreadable(val count: Int) : Notice
    data object NoScreen : Notice
    data object NoPicker : Notice
}

data class AppState(
    val connection: Connection = Connection.Waiting,
    /** False if the phone could not start advertising itself. */
    val discoverable: Boolean = true,
    val selected: List<OutgoingFile> = emptyList(),
    val phase: Phase = Phase.Idle,
    val bluetoothOnly: Boolean = false,
    val notice: Notice? = null,
    /** Folders chosen for some of the offered files, by their position. */
    val destinations: Map<Int, Folder> = emptyMap(),
    /** Where the last files received are, without repeating; null is Downloads. */
    val saved: List<Folder?> = emptyList(),
    /** Texts and links received in the last transfer; they are not saved anywhere. */
    val texts: List<String> = emptyList(),
    /** The last thing that failed, for the report. */
    val problem: String? = null,
)

/**
 * Ties together NFC, Bluetooth and the conversation with the other phone. All mutable state is touched
 * only from [exec]; public functions return right away and can be called from the UI.
 */
class TransferController(
    private val packageName: String,
    private val deviceName: () -> String,
    private val transport: Transport,
    private val sink: FileSink,
    private val wifi: () -> WifiLink?,
    private val onConnected: () -> Unit,
) {
    private class Hosting(val listener: Listener, val session: HostSession, val since: Long)

    private val exec = Executors.newSingleThreadScheduledExecutor { Thread(it, "typ-state").apply { isDaemon = true } }
    private val mutableState = MutableStateFlow(AppState())
    val state = mutableState.asStateFlow()

    @Volatile private var screens = emptySet<Screen>()
    private var unattendedSince: Long? = null
    private var ready = false
    private var hosting: Hosting? = null
    private var pendingTag: TagInfo? = null
    private var connector: Connector? = null

    /**
     * If both phones read each other at once, two crossed connections must not remain. Under this lock it
     * is decided, only once, whether this phone calls ([target]) or answers ([answering]).
     */
    private val roleLock = Any()
    private var target: TagInfo? = null
    private var answering: Link? = null
    /** Already connected: set at the same time the role is released, leaving no gap for a second one. */
    private var taken = false

    private var session: PeerSession? = null
    /** Session closed by the person themselves: no need to tell them it disconnected. */
    private var left: PeerSession? = null

    /** What the other phone reads over NFC; null when the app is not visible or is already connected. */
    @Volatile var tagMessage: ByteArray? = null
        private set
    @Volatile private var lastRead = 0L

    init {
        exec.scheduleWithFixedDelay({ closeIfUnattended(); rotateIfOld() }, 10, 10, TimeUnit.SECONDS)
    }

    fun setVisible(screen: Screen, value: Boolean) {
        screens = if (value) screens + screen else screens - screen
        if (screens.none { it.readable }) tagMessage = null
        exec.execute { sync() }
    }

    fun setReady(value: Boolean) = exec.execute { ready = value; sync() }

    fun onTagRead() { lastRead = System.nanoTime() }

    /** We touched a phone with the app open. If permissions are missing, it connects once they are granted. */
    fun onPeerTag(tag: TagInfo) = exec.execute {
        if (session != null) {
            mutableState.update { it.copy(notice = Notice.AlreadyConnected) }
        } else {
            pendingTag = tag
            sync()
        }
    }

    /** We touched a phone with the app open that can't connect. If we are already joined to it, that is expected. */
    fun onPeerBusy() = exec.execute {
        mutableState.update {
            if (pendingTag == null && it.connection == Connection.Waiting && it.phase == Phase.Idle) it.copy(notice = Notice.ConnectFailed, problem = "the other phone could not connect") else it
        }
    }

    fun select(files: List<OutgoingFile>) = exec.execute {
        val all = mutableState.value.selected + files
        mutableState.update {
            it.copy(
                selected = all.take(PeerSession.MAX_FILES),
                notice = if (all.size > PeerSession.MAX_FILES) Notice.TooManyFiles(PeerSession.MAX_FILES) else it.notice,
            )
        }
    }

    fun unselect(file: OutgoingFile) = mutableState.update { it.copy(selected = it.selected - file) }
    fun setBluetoothOnly(value: Boolean) = mutableState.update { it.copy(bluetoothOnly = value) }
    fun showNotice(notice: Notice) = mutableState.update { it.copy(notice = notice) }
    fun clearNotice() = mutableState.update { it.copy(notice = null) }

    fun saveTo(index: Int, folder: Folder) = exec.execute {
        mutableState.update { if (it.phase is Phase.Incoming) it.copy(destinations = it.destinations + (index to folder)) else it }
    }
    fun onSaved(folder: Folder?) = mutableState.update { if (folder in it.saved) it else it.copy(saved = it.saved + folder) }
    fun onText(text: String) = mutableState.update { it.copy(texts = it.texts + text) }

    fun send() = exec.execute { offerSelected() }
    fun accept() = exec.execute { session?.accept(!mutableState.value.bluetoothOnly) }
    fun reject() = exec.execute { session?.reject() }
    fun cancel() = exec.execute { session?.cancel() }
    fun dismissResult() = exec.execute {
        session?.dismissResult() ?: mutableState.update { it.copy(phase = Phase.Idle) }
        sync()
    }
    fun disconnect() = exec.execute { left = session; session?.close() }

    /** The person closes the card: a running transfer goes on; anything else ends. */
    fun leave() = exec.execute {
        val phase = mutableState.value.phase
        val s = session
        when {
            phase.isActive -> Unit
            phase is Phase.Incoming -> {
                left = s
                s?.reject()
                // Leaves time for the other phone to receive the rejection before the link is cut.
                exec.schedule({ if (session === s) s?.close() }, 700, TimeUnit.MILLISECONDS)
            }
            else -> {
                pendingTag = null
                connector?.let { runCatching { it.close() } }
                connector = null
                synchronized(roleLock) { target = null }
                mutableState.update { it.copy(connection = if (s == null) Connection.Waiting else it.connection, phase = Phase.Idle, selected = emptyList(), notice = null) }
                left = s
                if (s == null) sync() else s.close()
            }
        }
    }

    // --- From here on, only from exec ---

    private fun sync() {
        val available = session == null && ready
        // While the result is showing no new connection is offered: phones still held together would join
        // again by themselves.
        val readable = screens.any { it.readable } && mutableState.value.phase !is Phase.Finished
        if (!available || !readable) stopHosting() else if (hosting == null) startHosting()
        if (available && screens.isNotEmpty()) {
            pendingTag?.let { pendingTag = null; connect(it) }
        }
    }

    private fun startHosting() {
        try {
            val listener = transport.listen()
            val new = Hosting(listener, HostSession(listener.psm), System.nanoTime())
            hosting = new
            listener.announce(new.session.sessionId) { ok -> exec.execute { if (hosting === new) discoverable(ok) } }
            if (target == null) tagMessage = NdefMessageBuilder.build(new.session.tag, packageName)
            discoverable(true)
            thread(name = "typ-accept", isDaemon = true) {
                try {
                    while (true) {
                        val link = listener.accept()
                        thread(name = "typ-handshake", isDaemon = true) { welcome(new, link) }
                    }
                } catch (_: Exception) {
                    // The listener was closed: by us, or because Bluetooth was turned off.
                    exec.execute { if (hosting === new) stopHosting() }
                }
            }
        } catch (_: Exception) {
            stopHosting()
            discoverable(false)
        }
    }

    private fun discoverable(ok: Boolean) = mutableState.update {
        it.copy(discoverable = ok, problem = if (ok) it.problem else "Bluetooth could not start")
    }

    private fun stopHosting() {
        tagMessage = null
        hosting?.let { runCatching { it.listener.close() } }
        hosting = null
    }

    /** Nobody is watching and nothing is being transferred: do not keep Bluetooth connected forever. */
    private fun closeIfUnattended() {
        val phase = mutableState.value.phase
        val idle = session != null && screens.isEmpty() && (phase == Phase.Idle || phase is Phase.Finished)
        if (!idle) { unattendedSince = null; return }
        val now = System.nanoTime()
        val since = unattendedSince ?: now.also { unattendedSince = it }
        if (now - since > TimeUnit.MINUTES.toNanos(3)) session?.close()
    }

    private fun rotateIfOld() {
        val h = hosting ?: return sync()
        val now = System.nanoTime()
        // Whoever has just read the tag may still be granting permissions.
        val recentlyRead = lastRead > h.since && now - lastRead < TimeUnit.SECONDS.toNanos(60)
        if (now - h.since > TimeUnit.MINUTES.toNanos(2) && !recentlyRead && target == null) {
            stopHosting()
            sync()
        }
    }

    private fun welcome(h: Hosting, link: Link) {
        val est = guarded(link) {
            Handshake.host(link, h.session, deviceName()) { peerSession -> answer(h, link, peerSession) }
        }
        exec.execute {
            synchronized(roleLock) {
                if (answering === link) answering = null
                if (est != null) taken = true
            }
            est?.let(::establish)
        }
    }

    private fun answer(h: Hosting, link: Link, peerSession: ByteArray): Boolean = synchronized(roleLock) {
        val t = target
        val calling = t != null && t.sessionId.contentEquals(peerSession)
        val accept = !taken && answering == null && (!calling || Handshake.staysHost(h.session.sessionId, peerSession))
        if (accept) answering = link
        accept
    }

    private fun connect(tag: TagInfo) {
        if (hosting?.session?.sessionId?.contentEquals(tag.sessionId) == true) return
        synchronized(roleLock) {
            if (taken || target != null || answering != null) return
            target = tag
        }
        tagMessage = null
        mutableState.update { it.copy(connection = Connection.Connecting, notice = null, phase = Phase.Idle) }
        val own = hosting?.session?.sessionId
        val c = transport.connector(tag)
        connector = c
        thread(name = "typ-connect", isDaemon = true) {
            val attempt = runCatching { c.connect() }
            val est = attempt.getOrNull()?.let { link ->
                guarded(link) { Handshake.client(link, tag, own, deviceName()) }
            }
            exec.execute {
                if (connector === c) {
                    connector = null
                    synchronized(roleLock) {
                        target = null
                        if (est != null) taken = true
                    }
                    if (est == null) {
                        mutableState.update {
                            it.copy(
                                connection = Connection.Waiting, notice = Notice.ConnectFailed,
                                problem = "connecting: " + (attempt.exceptionOrNull()?.let { e -> e.javaClass.simpleName } ?: "handshake"),
                            )
                        }
                        // Keep answering: the other phone may have rejected us because it is the one calling.
                        hosting?.takeIf { screens.any(Screen::readable) }?.let { tagMessage = NdefMessageBuilder.build(it.session.tag, packageName) }
                        sync()
                    } else establish(est)
                } else est?.channel?.close() // cancelled, or the other phone connected first
            }
        }
    }

    /** A handshake that never ends must not keep the link open forever. */
    private fun guarded(link: Link, handshake: () -> Established): Established? {
        val watchdog = exec.schedule({ runCatching { link.close() } }, 12, TimeUnit.SECONDS)
        return try {
            handshake().takeIf { watchdog.cancel(false) }
        } catch (_: Exception) {
            runCatching { link.close() }
            null
        }
    }

    private fun establish(est: Established) {
        if (session != null) return est.channel.close()
        connector?.let { runCatching { it.close() } }
        connector = null
        synchronized(roleLock) { target = null }
        pendingTag = null
        lateinit var new: PeerSession
        new = PeerSession(est, sink, { if (mutableState.value.bluetoothOnly) null else wifi() }) { phase ->
            exec.execute { onPhase(new, phase) }
        }
        session = new
        stopHosting()
        mutableState.update {
            it.copy(connection = Connection.Connected(est.peerName, est.code), phase = Phase.Idle, notice = null)
        }
        onConnected()
        new.start()
        offerSelected()
    }

    private fun offerSelected() {
        val s = mutableState.value
        if (s.selected.isNotEmpty()) session?.offer(s.selected, !s.bluetoothOnly)
    }

    private fun onPhase(from: PeerSession, phase: Phase) {
        if (session !== from) return
        if (phase == Phase.Closed) {
            session = null
            synchronized(roleLock) { taken = false }
            mutableState.update {
                val finished = it.phase is Phase.Finished
                it.copy(
                    connection = Connection.Waiting,
                    phase = if (finished) it.phase else Phase.Idle,
                    notice = if (finished || left === from) null else Notice.Disconnected,
                )
            }
            left = null
            return sync()
        }
        mutableState.update {
            val sent = phase is Phase.Finished && phase.outgoing && phase.result == Result.Success
            val new = it.copy(phase = phase, selected = if (sent) emptyList() else it.selected, problem = problem(it.phase, phase) ?: it.problem)
            if (phase is Phase.Incoming) new.copy(destinations = emptyMap(), saved = emptyList(), texts = emptyList()) else new
        }
        if (phase is Phase.Incoming || phase is Phase.Offering) left = null
        if (phase is Phase.Finished && phase.result == Result.Success) onAllSent(from, phase.outgoing)
    }

    private fun problem(before: Phase, now: Phase): String? {
        val failed = (now as? Phase.Finished)?.result as? Result.Failed ?: return null
        if (failed.reason == FailReason.CANCELLED) return null
        return listOfNotNull(
            failed.reason.name, if (now.outgoing) "sending" else "receiving",
            (before as? Phase.Transferring)?.let { if (it.overWifi) "Wi-Fi Direct" else "Bluetooth" },
            if (failed.byPeer) "reported by the other phone" else null,
        ).joinToString()
    }

    /** Transfer complete: end the connection, unless this phone still has something to send. */
    private fun onAllSent(from: PeerSession, outgoing: Boolean) {
        if (!outgoing && mutableState.value.selected.isNotEmpty()) return offerSelected()
        left = from
        // The sender disconnects after a short delay, in case the other replies with its own files. The
        // receiver waits a bit longer and only disconnects if the sender did not.
        exec.schedule({
            if (session === from && !mutableState.value.phase.isActive && mutableState.value.phase !is Phase.Incoming) from.close()
        }, if (outgoing) 1_500 else 5_000, TimeUnit.MILLISECONDS)
    }
}

/** A transfer is running and must go on even if the screen is hidden. */
val Phase.isActive get() = this is Phase.Offering || this is Phase.Preparing || this is Phase.Transferring
