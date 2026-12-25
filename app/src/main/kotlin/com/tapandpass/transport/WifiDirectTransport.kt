package com.tapandpass.transport

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import com.tapandpass.Requirements
import com.tapandpass.core.Link
import com.tapandpass.core.WifiCredentials
import com.tapandpass.core.WifiLink
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * Single-use Wi-Fi Direct network. Setting the name and passphrase in advance (delivered over the
 * encrypted Bluetooth channel) lets the other phone join without the system's invitation dialog.
 */
@SuppressLint("MissingPermission") // create() checks the permission
class WifiDirectTransport private constructor(context: Context, private val manager: WifiP2pManager) : WifiLink {
    private val channel: WifiP2pManager.Channel =
        manager.initialize(context, context.mainLooper, null) ?: throw IOException("No Wi-Fi Direct")
    @Volatile private var closed = false
    @Volatile private var server: ServerSocket? = null
    @Volatile private var peer: Socket? = null

    override fun host(): WifiCredentials {
        val credentials = WifiCredentials(
            "DIRECT-${random(2)}-TapAndPass", random(20),
            ServerSocket(0).also { server = it }.localPort,
        )
        runCatching { action { manager.removeGroup(channel, it) } } // leftovers from another app or attempt
        retry { action { manager.createGroup(channel, config(credentials), it) } }
        poll {
            query<WifiP2pGroup?> { done -> manager.requestGroupInfo(channel) { done(it) } }
                ?.takeIf { it.isGroupOwner && it.networkName == credentials.network }
        }
        return credentials
    }

    override fun accept(timeoutMillis: Int): Link {
        val s = server ?: throw IOException("Network closed")
        s.soTimeout = timeoutMillis
        return SocketLink(s.accept().also { peer = it })
    }

    override fun join(credentials: WifiCredentials): Link {
        runCatching { action { manager.removeGroup(channel, it) } }
        retry { action { manager.connect(channel, config(credentials), it) } }
        val address = poll {
            query<WifiP2pInfo?> { done -> manager.requestConnectionInfo(channel) { done(it) } }
                ?.takeIf { it.groupFormed && !it.isGroupOwner }?.groupOwnerAddress
        }
        return retry {
            val socket = Socket().also { peer = it }
            try {
                socket.connect(InetSocketAddress(address, credentials.port), 5_000)
            } catch (e: IOException) {
                socket.close()
                throw e
            }
            SocketLink(socket)
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { peer?.close() }
        runCatching { server?.close() }
        runCatching { manager.cancelConnect(channel, null) }
        runCatching { action { manager.removeGroup(channel, it) } }
        channel.close()
    }

    private fun config(c: WifiCredentials) =
        WifiP2pConfig.Builder().setNetworkName(c.network).setPassphrase(c.passphrase).enablePersistentMode(false).build()

    private fun action(call: (WifiP2pManager.ActionListener) -> Unit) {
        val done = CompletableFuture<Unit>()
        call(object : WifiP2pManager.ActionListener {
            override fun onSuccess() { done.complete(Unit) }
            override fun onFailure(reason: Int) { done.completeExceptionally(IOException("Wi-Fi Direct: $reason")) }
        })
        done.get(8, TimeUnit.SECONDS)
    }

    private fun <T> query(call: ((T) -> Unit) -> Unit): T {
        val done = CompletableFuture<T>()
        call { done.complete(it) }
        return done.get(5, TimeUnit.SECONDS)
    }

    private fun <T> retry(block: () -> T): T {
        var last: Exception? = null
        repeat(3) {
            check()
            try { return block() } catch (e: Exception) { last = e; Thread.sleep(700) }
        }
        throw IOException(last)
    }

    private fun <T : Any> poll(block: () -> T?): T {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(12)
        while (System.nanoTime() < end) {
            check()
            block()?.let { return it }
            Thread.sleep(300)
        }
        throw IOException("The Wi-Fi Direct network does not respond")
    }

    private fun check() { if (closed) throw IOException("Cancelled") }

    private class SocketLink(private val socket: Socket) : Link {
        override val input = socket.getInputStream()
        override val output = socket.getOutputStream()
        override fun setReadTimeout(millis: Int) { socket.soTimeout = millis }
        override fun close() = socket.close()
    }

    companion object {
        private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"

        private fun random(size: Int): String = SecureRandom().let { r -> String(CharArray(size) { ALPHABET[r.nextInt(ALPHABET.length)] }) }

        /** null if this phone cannot use it now: the transfer will go over Bluetooth. */
        fun create(context: Context): WifiLink? {
            val app = context.applicationContext
            val usable = app.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT) &&
                app.getSystemService(WifiManager::class.java)?.isWifiEnabled == true &&
                Requirements.canUseWifiDirect(app)
            val manager = app.getSystemService(WifiP2pManager::class.java)
            return if (usable && manager != null) WifiDirectTransport(app, manager) else null
        }
    }
}
