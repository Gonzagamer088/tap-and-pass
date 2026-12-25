package com.tapandpass.core

import java.io.DataInputStream
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyPair

/** Session offered over NFC by the phone that has the app open. */
class HostSession(val psm: Int) {
    val sessionId = Crypto.randomBytes(TagInfo.ID_SIZE)
    val token = Crypto.randomBytes(TagInfo.ID_SIZE)
    internal val keys: KeyPair = Crypto.newKeyPair()
    val tag = TagInfo(sessionId, token, psm, Crypto.encodePublic(keys))
}

class Established(
    val channel: SecureChannel,
    val isHost: Boolean,
    /** May be empty. */
    val peerName: String,
    /** Four digits that must match on both screens. */
    val code: String,
    private val master: ByteArray,
) {
    /** Extra data channel for one transfer, with keys that are never reused. */
    fun dataChannel(link: Link, transferId: Long): SecureChannel {
        val keys = Crypto.hkdf(master, ByteArray(32), "wifi:$transferId".toByteArray(), 64)
        return Handshake.channel(link, keys, isHost)
    }
}

object Handshake {
    private const val MAGIC = 0x54595031 // "TYP1"
    private const val MAX_NAME = 60

    /** Side that read the tag. [ownSessionId] is its own session, if it had the app open too. */
    fun client(link: Link, tag: TagInfo, ownSessionId: ByteArray?, name: String): Established = secured {
        val keys = Crypto.newKeyPair()
        val publicKey = Crypto.encodePublic(keys)
        val own = ownSessionId ?: ByteArray(TagInfo.ID_SIZE)
        val hello = Wire.write { writeInt(MAGIC); write(tag.sessionId); write(own); write(publicKey) }
        link.output.write(hello)
        link.output.flush()
        val material = derive(Crypto.agree(keys, tag.publicKey), tag, own, publicKey)
        val channel = channel(link, material, isHost = false)
        channel.write(encodeName(name))
        Established(channel, false, decodeName(channel.read()), code(material), master(material))
    }

    /**
     * Side that offered the tag. Fails if whoever connects has not really read it. [accept] receives the
     * other phone's session and settles the tie when both have read each other at once.
     */
    fun host(link: Link, session: HostSession, name: String, accept: (ByteArray) -> Boolean): Established = secured {
        val input = DataInputStream(link.input)
        if (input.readInt() != MAGIC) throw IOException("Unknown connection")
        val id = ByteArray(TagInfo.ID_SIZE).also(input::readFully)
        if (!id.contentEquals(session.sessionId)) throw IOException("Expired session")
        val peerSession = ByteArray(TagInfo.ID_SIZE).also(input::readFully)
        val peerKey = ByteArray(Crypto.PUBLIC_KEY_SIZE).also(input::readFully)
        val material = derive(Crypto.agree(session.keys, peerKey), session.tag, peerSession, peerKey)
        val channel = channel(link, material, isHost = true)
        val peerName = decodeName(channel.read()) // proves that it knows the token
        if (!accept(peerSession)) throw IOException("The other phone is the host")
        channel.write(encodeName(name))
        Established(channel, true, peerName, code(material), master(material))
    }

    /** Tie-break: if both have read each other, the one with the lower identifier remains the host. */
    fun staysHost(own: ByteArray, peer: ByteArray): Boolean {
        for (i in own.indices) {
            val a = own[i].toInt() and 0xFF
            val b = peer[i].toInt() and 0xFF
            if (a != b) return a < b
        }
        return true
    }

    internal fun channel(link: Link, keys: ByteArray, isHost: Boolean): SecureChannel {
        val hostKey = keys.copyOfRange(0, 32)
        val clientKey = keys.copyOfRange(32, 64)
        return if (isHost) SecureChannel(link, hostKey, clientKey) else SecureChannel(link, clientKey, hostKey)
    }

    private fun derive(shared: ByteArray, tag: TagInfo, clientSession: ByteArray, clientKey: ByteArray) =
        Crypto.hkdf(shared, tag.token, tag.encode() + clientSession + clientKey, 100)

    private fun master(material: ByteArray) = material.copyOfRange(64, 96)

    private fun code(material: ByteArray): String {
        val n = ((material[96].toInt() and 0x7F) shl 24) or ((material[97].toInt() and 0xFF) shl 16) or
            ((material[98].toInt() and 0xFF) shl 8) or (material[99].toInt() and 0xFF)
        return (n % 10_000).toString().padStart(4, '0')
    }

    private fun encodeName(name: String) = Wire.write { writeUTF(name.take(MAX_NAME)) }

    private fun decodeName(data: ByteArray): String =
        Wire.read(data) { readUTF() }.filterNot { it.isISOControl() }.take(MAX_NAME)

    private inline fun <T> secured(block: () -> T): T = try {
        block()
    } catch (e: GeneralSecurityException) {
        throw IOException("Could not establish a secure connection", e)
    }
}
