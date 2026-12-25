package com.tapandpass.core

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object Crypto {
    /** Uncompressed P-256 point: 0x04 + X + Y. */
    const val PUBLIC_KEY_SIZE = 65
    private val random = SecureRandom()

    private val curve: ECParameterSpec by lazy {
        AlgorithmParameters.getInstance("EC").run {
            init(ECGenParameterSpec("secp256r1"))
            getParameterSpec(ECParameterSpec::class.java)
        }
    }

    fun randomBytes(size: Int) = ByteArray(size).also(random::nextBytes)

    fun newKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec("secp256r1"), random)
            generateKeyPair()
        }

    fun encodePublic(pair: KeyPair): ByteArray {
        val point = (pair.public as ECPublicKey).w
        return byteArrayOf(4) + fixed32(point.affineX) + fixed32(point.affineY)
    }

    fun agree(own: KeyPair, peer: ByteArray): ByteArray {
        val key = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(decodePoint(peer), curve))
        return KeyAgreement.getInstance("ECDH").run {
            init(own.private)
            doPhase(key, true)
            generateSecret()
        }
    }

    fun hkdf(secret: ByteArray, salt: ByteArray, info: ByteArray, size: Int): ByteArray {
        require(size <= 255 * 32)
        val prk = hmac(salt, secret)
        val out = ByteArray(size)
        var block = ByteArray(0)
        var done = 0
        var counter = 1
        while (done < size) {
            block = hmac(prk, block + info + counter.toByte())
            val n = minOf(block.size, size - done)
            block.copyInto(out, done, 0, n)
            done += n
            counter++
        }
        return out
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }

    private fun decodePoint(data: ByteArray): ECPoint {
        if (data.size != PUBLIC_KEY_SIZE || data[0].toInt() != 4) throw GeneralSecurityException("Invalid key")
        val x = BigInteger(1, data.copyOfRange(1, 33))
        val y = BigInteger(1, data.copyOfRange(33, 65))
        // A point outside the curve would allow the private key to be deduced.
        val p = (curve.curve.field as ECFieldFp).p
        val right = x.pow(3).add(curve.curve.a.multiply(x)).add(curve.curve.b).mod(p)
        if (x >= p || y >= p || y.pow(2).mod(p) != right) throw GeneralSecurityException("Invalid key")
        return ECPoint(x, y)
    }

    private fun fixed32(n: BigInteger): ByteArray {
        val raw = n.toByteArray()
        val out = ByteArray(32)
        val size = minOf(raw.size, 32)
        raw.copyInto(out, 32 - size, raw.size - size)
        return out
    }
}
