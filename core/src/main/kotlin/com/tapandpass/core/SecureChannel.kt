package com.tapandpass.core

import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Bidirectional connection already open: Bluetooth, Wi-Fi Direct or a socket in tests. */
interface Link : Closeable {
    val input: InputStream
    val output: OutputStream

    /** 0 = no limit. Links that do not support it ignore it. */
    fun setReadTimeout(millis: Int) {}
}

/**
 * AES-256-GCM frames: length (4 bytes, authenticated) + ciphertext. The frame number is the nonce, so
 * an altered, repeated or out-of-order frame is rejected. Each key must be used in a single channel
 * and direction.
 */
class SecureChannel(private val link: Link, sendKey: ByteArray, receiveKey: ByteArray) : Closeable {
    private val input = DataInputStream(link.input)
    private val sendKey = SecretKeySpec(sendKey, "AES")
    private val receiveKey = SecretKeySpec(receiveKey, "AES")
    private val sendCipher = Cipher.getInstance(TRANSFORMATION)
    private val receiveCipher = Cipher.getInstance(TRANSFORMATION)
    private var sent = 0L
    private var received = 0L

    @Synchronized
    fun write(plain: ByteArray) {
        if (plain.size > MAX_PLAIN) throw IOException("Message too large")
        val size = plain.size + TAG_SIZE
        val header = ByteBuffer.allocate(4).putInt(size).array()
        sendCipher.init(Cipher.ENCRYPT_MODE, sendKey, nonce(sent++))
        sendCipher.updateAAD(header)
        val frame = header.copyOf(4 + size)
        sendCipher.doFinal(plain, 0, plain.size, frame, 4)
        link.output.write(frame)
        link.output.flush()
    }

    /** Must only be called from one thread at a time. */
    fun read(): ByteArray {
        val size = input.readInt()
        if (size !in TAG_SIZE..MAX_PLAIN + TAG_SIZE) throw IOException("Invalid frame")
        val data = ByteArray(size)
        input.readFully(data)
        try {
            receiveCipher.init(Cipher.DECRYPT_MODE, receiveKey, nonce(received++))
            receiveCipher.updateAAD(ByteBuffer.allocate(4).putInt(size).array())
            return receiveCipher.doFinal(data)
        } catch (e: GeneralSecurityException) {
            throw IOException("Altered frame or wrong key", e)
        }
    }

    fun setReadTimeout(millis: Int) = link.setReadTimeout(millis)

    override fun close() = link.close()

    private fun nonce(counter: Long) =
        GCMParameterSpec(TAG_SIZE * 8, ByteBuffer.allocate(12).putInt(0).putLong(counter).array())

    companion object {
        const val MAX_PLAIN = 256 * 1024
        private const val TAG_SIZE = 16
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
