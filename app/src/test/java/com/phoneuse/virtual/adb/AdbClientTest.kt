package com.phoneuse.virtual.adb

import java.security.KeyPairGenerator
import java.security.spec.RSAKeyGenParameterSpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The parts of the ported adb client that can be checked without a device. */
class AdbClientTest {
    @Test
    fun `message round trip keeps command args and data`() {
        val original = AdbMessage(AdbMessage.OPEN, 7, 0, "exec:id\u0000".toByteArray())
        val decoded = AdbMessage.read(java.io.DataInputStream(original.encode().inputStream()))!!
        assertEquals(AdbMessage.OPEN, decoded.command)
        assertEquals(7, decoded.arg0)
        assertEquals(0, decoded.arg1)
        assertArrayEquals("exec:id\u0000".toByteArray(), decoded.data)
    }

    @Test
    fun `checksum is the unsigned sum of the data`() {
        assertEquals(3 + 255, AdbMessage.checksum(byteArrayOf(3, 255.toByte())))
    }

    @Test
    fun `a packet with a broken magic is refused`() {
        val bytes = AdbMessage(AdbMessage.CNXN, 1, 2).encode()
        bytes[20] = 0 // the inverted command no longer matches
        try {
            AdbMessage.read(java.io.DataInputStream(bytes.inputStream()))
            throw AssertionError("expected a refusal")
        } catch (e: java.io.IOException) {
            assertTrue(e.message!!.contains("magic"))
        }
    }

    @Test
    fun `stream end before data is not an error`() {
        assertNull(AdbMessage.read(java.io.DataInputStream(ByteArray(0).inputStream())))
    }

    @Test
    fun `adb only reaches this phone`() {
        assertNotNull(AdbHosts.ownAddress("127.0.0.1"))
        assertNotNull(AdbHosts.ownAddress("localhost"))
        assertNull(AdbHosts.ownAddress("example.com"))
        assertNull(AdbHosts.ownAddress("192.0.2.7"))
        assertNull(AdbHosts.ownAddress("10.0.0.1 "))
        assertNull(AdbHosts.ownAddress("127.1"))
    }

    @Test
    fun `the identity keeps its key through pkcs8 and signs a certificate`() {
        val identity = AdbIdentity.generate("phoneuse@test")
        val back = AdbIdentity.fromPkcs8(identity.keyPair.private.encoded, "phoneuse@test")
        assertArrayEquals(identity.publicKey.modulus.toByteArray(), back.publicKey.modulus.toByteArray())
        assertEquals(identity.publicKey.publicExponent, back.publicKey.publicExponent)

        val key = AdbPublicKey.encode(identity.publicKey)
        assertEquals(AdbPublicKey.SIZE, key.size)
        assertEquals(64, java.nio.ByteBuffer.wrap(key).order(java.nio.ByteOrder.LITTLE_ENDIAN).int)

        val certificate = identity.certificate
        assertArrayEquals(identity.publicKey.encoded, certificate.publicKey.encoded)
        certificate.verify(identity.publicKey)
    }

    @Test
    fun `the keystore line has no whitespace besides its one separator`() {
        val identity = AdbIdentity.generate("phoneuse@Pixel 8")
        val line = identity.adbPublicKey
        assertEquals(1, line.count { it == ' ' })
        assertFalse(line.substringAfter(' ').any { it.isWhitespace() })
    }

    @Test
    fun `spake2 constant points are the ones derived from the seeds`() {
        assertEquals(Spake2.derivePoint(Spake2.SEED_M), Spake2.M)
        assertEquals(Spake2.derivePoint(Spake2.SEED_N), Spake2.N)
    }

    @Test
    fun `both sides of a pairing derive the same key and can talk`() {
        val code = "123456".toByteArray()
        val client = PairingAuth.client(code, ByteArray(64) { it.toByte() })
        val server = PairingAuth.server(code, ByteArray(64) { (it * 3).toByte() })
        server.initCipher(client.message)
        client.initCipher(server.message)

        val message = "hello pairing".toByteArray()
        assertArrayEquals(message, server.decrypt(client.encrypt(message)))

        val reply = ByteArray(PairingAuthTest.SIZE) { 1 }
        assertArrayEquals(reply, client.decrypt(server.encrypt(reply)))
    }

    @Test
    fun `hkdf matches the rfc 5869 test vector`() {
        val ikm = ByteArray(22) { 0x0b }
        val salt = ByteArray(13) { it.toByte() }
        val info = ByteArray(10) { (0xf0 + it).toByte() }
        val okm = Hkdf.sha256(ikm, salt, info, 42)
        assertEquals(
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865",
            okm.joinToString("") { "%02x".format(it) },
        )
    }
}

private object PairingAuthTest {
    const val SIZE = 64
}
