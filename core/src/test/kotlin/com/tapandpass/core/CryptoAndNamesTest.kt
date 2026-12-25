package com.tapandpass.core

import org.junit.Assert.*
import org.junit.Test
import java.security.GeneralSecurityException

class CryptoAndNamesTest {
    @Test fun `hkdf matches RFC 5869 test case 1`() {
        val okm = Crypto.hkdf(ByteArray(22) { 0x0b }, Hex.decode("000102030405060708090a0b0c"), Hex.decode("f0f1f2f3f4f5f6f7f8f9"), 42)
        assertArrayEquals(Hex.decode("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"), okm)
    }

    @Test fun `a point outside the curve is rejected`() {
        val bad = Crypto.encodePublic(Crypto.newKeyPair()).also { it[64] = (it[64].toInt() xor 1).toByte() }
        assertThrows(GeneralSecurityException::class.java) { Crypto.agree(Crypto.newKeyPair(), bad) }
    }

    @Test fun `names cannot escape the folder`() {
        assertEquals("passwd", FileNames.sanitize("../../etc/passwd"))
        assertEquals("evil.exe", FileNames.sanitize("C:\\Windows\\evil.exe"))
        assertEquals("file", FileNames.sanitize(".."))
        assertEquals("file", FileNames.sanitize("a/"))
        assertEquals("nomedia", FileNames.sanitize(".nomedia"))
        assertEquals("a_b.txt", FileNames.sanitize("a:b.txt"))
        assertEquals("photogpj.exe", FileNames.sanitize("photo\u202Egpj.exe"))
        assertEquals("café 1 😀.jpg", FileNames.sanitize("café 1 😀.jpg"))
        val long = FileNames.sanitize("😀".repeat(200) + ".jpg")
        assertTrue(long.length <= 120 && long.endsWith(".jpg"))
        assertFalse(long.substringBefore(".jpg").last().isHighSurrogate())
    }
}
