package com.phoneuse.virtual

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading the pairing window's words: the shapes real builds print, and the ones that must be left alone. */
class PairingScreenTextTest {
    @Test
    fun `pixel pairing dialog gives the code and the port`() {
        val reading = PairingScreenText.read(
            listOf(
                "Pair device with pairing code",
                "On your device, go to Settings > System > Developer options > Wireless debugging and pair with the code below.",
                "Wi-Fi pairing code",
                "123456",
                "IP address & Port",
                "192.168.0.5:37123",
            ),
        )
        assertEquals("123456", reading.code)
        assertEquals(37123, reading.port)
        assertTrue(reading.complete)
    }

    @Test
    fun `korean samsung pairing dialog reads the same way`() {
        val reading = PairingScreenText.read(
            listOf(
                "페어링 코드로 기기 페어링",
                "Wi-Fi 페어링 코드",
                "482 913",
                "IP 주소 및 포트",
                "192.168.219.104:41837",
            ),
        )
        assertEquals("482913", reading.code)
        assertEquals(41837, reading.port)
    }

    @Test
    fun `port alone in its node is read`() {
        val reading = PairingScreenText.read(listOf("페어링 코드로 기기 페어링", "735201", "192.168.0.7", ":39175"))
        assertEquals("735201", reading.code)
        assertEquals(39175, reading.port)
    }

    @Test
    fun `named port line is read`() {
        val reading = PairingScreenText.read(listOf("Pair with code", "114 730", "Port: 40001"))
        assertEquals("114730", reading.code)
        assertEquals(40001, reading.port)
    }

    @Test
    fun `two different codes yield none`() {
        val reading = PairingScreenText.read(listOf("페어링", "111111", "222222", "192.168.0.5:37123"))
        assertNull(reading.code)
    }

    @Test
    fun `the wireless debugging page without a code is not a pairing window`() {
        val texts = listOf(
            "Wireless debugging",
            "Use wireless debugging",
            "IP address & Port",
            "192.168.0.5:5555",
            "Pair device with pairing code",
            "Paired devices",
        )
        assertFalse(PairingScreenText.pairingWindow(texts))
        assertNull(PairingScreenText.read(texts).code)
    }

    @Test
    fun `many digits that are not six are not a code`() {
        val reading = PairingScreenText.read(listOf("무선 디버깅", "5555", "12:3456", "1234567"))
        assertNull(reading.code)
        assertNull(reading.port)
    }

    @Test
    fun `code with a port makes the window a pairing window even without a title`() {
        val texts = listOf("123456", "10.0.0.2:37001")
        assertTrue(PairingScreenText.pairingWindow(texts))
    }

    @Test
    fun `ipv6 address keeps its own port`() {
        val reading = PairingScreenText.read(listOf("pairing", "654321", "[fe80::1%wlan0]:37123"))
        assertEquals("654321", reading.code)
        assertEquals(37123, reading.port)
    }

    @Test
    fun `a label and the code in one node are read`() {
        // Samsung One UI (and some others) print the label and the digits as one text node.
        assertEquals("123456", PairingScreenText.read(listOf("Wi-Fi 페어링 코드 123456", "192.168.0.5:37123")).code)
        assertEquals("654321", PairingScreenText.read(listOf("Pairing code: 654321")).code)
        assertEquals("482913", PairingScreenText.read(listOf("페어링 코드 482 913")).code)
        // The same node and the plain node are one code, not two.
        assertEquals("123456", PairingScreenText.read(listOf("페어링 코드 123456", "123456")).code)
    }

    @Test
    fun `a number without a code word is never a code`() {
        assertNull(PairingScreenText.read(listOf("배터리 87", "저장 공간 128", "192.168.0.5:37123")).code)
        // A port or an address is not a code even next to the pairing title.
        assertNull(PairingScreenText.read(listOf("페어링 코드로 기기 페어링", "192.168.0.5:37123")).code)
    }

    @Test
    fun `two labeled codes still yield none`() {
        assertNull(PairingScreenText.read(listOf("페어링 코드 111111", "페어링 코드 222222")).code)
    }
}
