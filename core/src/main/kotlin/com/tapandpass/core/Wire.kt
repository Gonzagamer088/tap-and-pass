package com.tapandpass.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

internal object Wire {
    fun write(block: DataOutputStream.() -> Unit): ByteArray =
        ByteArrayOutputStream().also { DataOutputStream(it).block() }.toByteArray()

    fun <T> read(data: ByteArray, block: DataInputStream.() -> T): T = DataInputStream(ByteArrayInputStream(data)).block()
}

data class FileInfo(val name: String, val size: Long, val mime: String) {
    /** A text or link to copy or open instead of saving it. Earlier versions save it as a file. */
    val isText get() = mime == TEXT && size <= MAX_TEXT

    companion object {
        const val TEXT = "application/vnd.tapandpass.text"
        const val MAX_TEXT = 64 * 1024L
    }
}

data class WifiCredentials(val network: String, val passphrase: String, val port: Int)

enum class FailReason { CANCELLED, NO_SPACE, STORAGE, CORRUPT, SOURCE, WIFI_LOST, PROTOCOL, BUSY }

internal sealed interface Message {
    val id: Long

    class Offer(override val id: Long, val wifi: Boolean, val files: List<FileInfo>) : Message
    class Accept(override val id: Long, val wifi: Boolean) : Message
    class Reject(override val id: Long, val reason: FailReason) : Message
    class Cancel(override val id: Long, val reason: FailReason) : Message
    class Wifi(override val id: Long, val credentials: WifiCredentials?) : Message
    class WifiResult(override val id: Long, val ok: Boolean) : Message
    class FileStart(override val id: Long, val index: Int) : Message
    class Data(override val id: Long, val frame: ByteArray) : Message
    class FileEnd(override val id: Long, val sha256: ByteArray) : Message
    class Done(override val id: Long) : Message

    companion object {
        const val DATA_HEADER = 9
        const val MAX_FILES = 200

        fun data(id: Long, source: ByteArray, size: Int): ByteArray {
            val frame = ByteArray(DATA_HEADER + size)
            java.nio.ByteBuffer.wrap(frame).put(8).putLong(id).put(source, 0, size)
            return frame
        }

        fun encode(m: Message): ByteArray = Wire.write {
            fun head(type: Int) { writeByte(type); writeLong(m.id) }
            when (m) {
                is Offer -> {
                    head(1); writeBoolean(m.wifi); writeInt(m.files.size)
                    m.files.forEach { writeUTF(it.name); writeLong(it.size); writeUTF(it.mime) }
                }
                is Accept -> { head(2); writeBoolean(m.wifi) }
                is Reject -> { head(3); writeByte(m.reason.ordinal) }
                is Cancel -> { head(4); writeByte(m.reason.ordinal) }
                is Wifi -> {
                    head(5); writeBoolean(m.credentials != null)
                    m.credentials?.let { writeUTF(it.network); writeUTF(it.passphrase); writeInt(it.port) }
                }
                is WifiResult -> { head(6); writeBoolean(m.ok) }
                is FileStart -> { head(7); writeInt(m.index) }
                is Data -> write(m.frame)
                is FileEnd -> { head(9); write(m.sha256) }
                is Done -> head(10)
            }
        }

        fun decode(frame: ByteArray): Message = Wire.read(frame) {
            val type = readByte().toInt()
            val id = readLong()
            when (type) {
                1 -> {
                    val wifi = readBoolean()
                    val count = readInt()
                    if (count !in 1..MAX_FILES) throw IOException("Invalid offer")
                    val files = List(count) {
                        val name = FileNames.sanitize(readUTF())
                        val size = readLong()
                        if (size !in 0..(1L shl 50)) throw IOException("Invalid offer")
                        FileInfo(name, size, readUTF().take(100))
                    }
                    Offer(id, wifi, files)
                }
                2 -> Accept(id, readBoolean())
                3 -> Reject(id, reason(readByte()))
                4 -> Cancel(id, reason(readByte()))
                5 -> Wifi(id, if (readBoolean()) WifiCredentials(readUTF(), readUTF(), readInt()) else null)
                6 -> WifiResult(id, readBoolean())
                7 -> FileStart(id, readInt())
                8 -> Data(id, frame)
                9 -> FileEnd(id, ByteArray(32).also(::readFully))
                10 -> Done(id)
                else -> throw IOException("Unknown message")
            }
        }

        private fun reason(b: Byte) = FailReason.entries.getOrElse(b.toInt()) { FailReason.PROTOCOL }
    }
}
