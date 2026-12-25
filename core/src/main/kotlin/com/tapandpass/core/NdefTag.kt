package com.tapandpass.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** What one phone learns from the other by touching it. [token] is never sent over Bluetooth. */
class TagInfo(
    val sessionId: ByteArray,
    val token: ByteArray,
    val psm: Int,
    val publicKey: ByteArray,
) {
    init {
        require(sessionId.size == ID_SIZE && token.size == ID_SIZE)
        require(psm in 1..0xFFFF)
        require(publicKey.size == Crypto.PUBLIC_KEY_SIZE)
    }

    fun encode(): ByteArray = ByteBuffer.allocate(SIZE)
        .put(VERSION).put(sessionId).put(token).putShort(psm.toShort()).put(publicKey).array()

    companion object {
        const val ID_SIZE = 16
        private const val VERSION: Byte = 1
        const val SIZE = 1 + ID_SIZE * 2 + 2 + Crypto.PUBLIC_KEY_SIZE

        /** Returns null if the data is not from this version of the app. */
        fun decode(data: ByteArray): TagInfo? {
            if (data.size != SIZE || data[0] != VERSION) return null
            val b = ByteBuffer.wrap(data, 1, SIZE - 1)
            val id = ByteArray(ID_SIZE).also { b.get(it) }
            val token = ByteArray(ID_SIZE).also { b.get(it) }
            val psm = b.short.toInt() and 0xFFFF
            val key = ByteArray(Crypto.PUBLIC_KEY_SIZE).also { b.get(it) }
            return if (psm == 0) null else TagInfo(id, token, psm, key)
        }
    }
}

/** NDEF message: our own MIME record plus the record that makes Android open this app. */
object NdefMessageBuilder {
    const val MIME_TYPE = "application/vnd.tapandpass.session"

    fun build(info: TagInfo, packageName: String) = message(info.encode(), packageName)

    /**
     * For when the app is visible but can't connect. It has to say something: when reading an empty tag,
     * Android asks which app to open.
     */
    fun busy(packageName: String) = message(ByteArray(0), packageName)

    private fun message(payload: ByteArray, packageName: String): ByteArray {
        val out = ByteArrayOutputStream()
        // 0x90: message begin + short record; 0x50: message end + short record.
        record(out, 0x90 or 0x02, MIME_TYPE, payload)
        record(out, 0x50 or 0x04, "android.com:pkg", packageName.toByteArray(Charsets.US_ASCII))
        return out.toByteArray()
    }

    private fun record(out: ByteArrayOutputStream, header: Int, type: String, payload: ByteArray) {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        require(typeBytes.size < 256 && payload.size < 256)
        out.write(header)
        out.write(typeBytes.size)
        out.write(payload.size)
        out.write(typeBytes)
        out.write(payload)
    }
}

/**
 * Read-only NFC Forum Type 4 tag. [currentMessage] returns the current NDEF message, or null if no
 * session is open; it is captured when the application is selected so that a read in progress never
 * mixes two sessions.
 */
class Type4Tag(private val currentMessage: () -> ByteArray?, private val onRead: () -> Unit = {}) {
    private var ndefFile: ByteArray? = null
    private var selected: ByteArray? = null

    fun process(apdu: ByteArray): ByteArray {
        if (apdu.size < 4) return WRONG_LENGTH
        if (apdu[0].toInt() != 0) return CLASS_NOT_SUPPORTED
        return when (apdu[1].toInt() and 0xFF) {
            0xA4 -> select(apdu)
            0xB0 -> readBinary(apdu)
            else -> INSTRUCTION_NOT_SUPPORTED
        }
    }

    fun reset() {
        ndefFile = null
        selected = null
    }

    private fun select(apdu: ByteArray): ByteArray {
        if (apdu.size < 5) return WRONG_LENGTH
        val length = apdu[4].toInt() and 0xFF
        if (apdu.size < 5 + length) return WRONG_LENGTH
        val data = apdu.copyOfRange(5, 5 + length)
        if (apdu[2].toInt() == 0x04) {
            reset()
            if (!data.contentEquals(AID)) return NOT_FOUND
            val message = currentMessage() ?: return NOT_FOUND
            ndefFile = ByteBuffer.allocate(2 + message.size)
                .putShort(message.size.toShort()).put(message).array()
            return OK
        }
        val ndef = ndefFile ?: return NOT_FOUND
        selected = when {
            data.contentEquals(CC_ID) -> capabilityContainer(ndef.size)
            data.contentEquals(NDEF_ID) -> ndef
            else -> null
        }
        return if (selected == null) NOT_FOUND else OK
    }

    private fun readBinary(apdu: ByteArray): ByteArray {
        val file = selected ?: return NOT_ALLOWED
        if (apdu.size < 5) return WRONG_LENGTH
        val offset = ((apdu[2].toInt() and 0xFF) shl 8) or (apdu[3].toInt() and 0xFF)
        val wanted = (apdu[4].toInt() and 0xFF).let { if (it == 0) 256 else it }
        if (offset > file.size) return WRONG_OFFSET
        val end = minOf(file.size, offset + minOf(wanted, MAX_READ))
        if (file === ndefFile && end == file.size) onRead()
        return file.copyOfRange(offset, end) + OK
    }

    private fun capabilityContainer(ndefSize: Int): ByteArray = ByteBuffer.allocate(15)
        .putShort(15).put(0x20)
        .putShort(MAX_READ.toShort()).putShort(0x34)
        .put(0x04).put(0x06).put(NDEF_ID).putShort(ndefSize.toShort())
        .put(0x00).put(0xFF.toByte()) // free to read, writing forbidden
        .array()

    companion object {
        private const val MAX_READ = 0xF0
        const val NDEF_AID = "D2760000850101"
        val AID = Hex.decode(NDEF_AID)
        private val CC_ID = Hex.decode("E103")
        private val NDEF_ID = Hex.decode("E104")
        val OK = Hex.decode("9000")
        val NOT_FOUND = Hex.decode("6A82")
        private val NOT_ALLOWED = Hex.decode("6986")
        private val WRONG_LENGTH = Hex.decode("6700")
        private val WRONG_OFFSET = Hex.decode("6B00")
        private val CLASS_NOT_SUPPORTED = Hex.decode("6E00")
        private val INSTRUCTION_NOT_SUPPORTED = Hex.decode("6D00")
    }
}

object Hex {
    fun decode(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
