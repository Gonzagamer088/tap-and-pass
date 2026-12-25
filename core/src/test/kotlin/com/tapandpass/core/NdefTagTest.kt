package com.tapandpass.core

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class NdefTagTest {
    private val aidSelect = Hex.decode("00A4040007D276000085010100")

    /** Same sequence Android uses: AID, CC, length and contents in chunks. */
    private fun readLikeAndroid(tag: Type4Tag): ByteArray {
        fun ok(apdu: ByteArray): ByteArray {
            val r = tag.process(apdu)
            assertArrayEquals(Type4Tag.OK, r.copyOfRange(r.size - 2, r.size))
            return r.copyOf(r.size - 2)
        }
        ok(aidSelect)
        ok(Hex.decode("00A4000C02E103"))
        val cc = ok(Hex.decode("00B000000F"))
        assertEquals(15, cc.size)
        assertEquals(0x20, cc[2].toInt())
        ok(Hex.decode("00A4000C02E104"))
        val length = ok(Hex.decode("00B0000002")).let { ((it[0].toInt() and 255) shl 8) or (it[1].toInt() and 255) }
        val maxRead = ((cc[3].toInt() and 255) shl 8) or (cc[4].toInt() and 255)
        val out = ByteArrayOutputStream()
        while (out.size() < length) {
            val offset = 2 + out.size()
            val n = minOf(maxRead, length - out.size(), 59)
            out.write(ok(byteArrayOf(0, 0xB0.toByte(), (offset shr 8).toByte(), offset.toByte(), n.toByte())))
        }
        return out.toByteArray()
    }

    @Test fun `a full read returns the message and notifies`() {
        val message = NdefMessageBuilder.build(HostSession(0x81).tag, "com.tapandpass")
        var reads = 0
        assertArrayEquals(message, readLikeAndroid(Type4Tag({ message }) { reads++ }))
        assertEquals(1, reads)
    }

    @Test fun `when it can't connect the tag still names the app`() {
        val message = NdefMessageBuilder.busy("com.tapandpass")
        val read = String(readLikeAndroid(Type4Tag({ message })), Charsets.US_ASCII)
        assertTrue(read.contains(NdefMessageBuilder.MIME_TYPE) && read.endsWith("com.tapandpass"))
    }

    @Test fun `without an open session the tag does not exist`() {
        assertArrayEquals(Type4Tag.NOT_FOUND, Type4Tag({ null }).process(aidSelect))
    }

    @Test fun `invalid commands do not break the tag`() {
        val tag = Type4Tag({ ByteArray(10) })
        listOf("", "00", "00A40400", "00A4040007D2", "00B00000", "00B0000002", "00B0FFFF02", "00D6000001AA", "80A40000", "00A4000C02E104")
            .forEach { assertNotEquals(0x90.toByte(), tag.process(Hex.decode(it))[0]) }
    }

    @Test fun `touch data survives encoding`() {
        val original = HostSession(0xC5).tag
        val copy = TagInfo.decode(original.encode())!!
        assertArrayEquals(original.encode(), copy.encode())
        assertEquals(0xC5, copy.psm)
        assertNull(TagInfo.decode(ByteArray(3)))
        assertNull(TagInfo.decode(original.encode().also { it[0] = 9 }))
    }
}
