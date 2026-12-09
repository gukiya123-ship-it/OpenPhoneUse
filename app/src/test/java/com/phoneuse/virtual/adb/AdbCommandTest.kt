package com.phoneuse.virtual.adb

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The script a background display command travels in: it must reach the device's shell unchanged. */
class AdbCommandTest {
    @Test
    fun `a script arrives byte for byte and reports its exit code`() {
        val script = "settings put global overlay_display_devices '1080x2400/420' && echo \"done\" | grep -q done"
        val command = AdbLink.shellCommand(script)
        assertTrue(command.startsWith("sh -c \"echo "))
        assertTrue(command.endsWith(" | base64 -d | sh 2>&1\""))

        val encoded = command.removePrefix("sh -c \"echo ").substringBefore(" | base64 -d")
        val payload = String(Base64.getDecoder().decode(encoded))
        assertTrue(payload.startsWith(script + "\n"))
        assertTrue(payload.contains("status=\$?"))
        assertTrue(payload.contains("__PHONEUSE_EXIT__"))
        // Nothing in the script can break out of the quoting that carries it.
        assertFalse(command.contains(script))
    }

    @Test
    fun `a script with quotes stays inside the base64 payload only`() {
        val script = "input text 'it''s' ; screencap -d 2 -p '/sdcard/a b.png'"
        val command = AdbLink.shellCommand(script)
        assertFalse(command.contains("'"))
        assertTrue(String(Base64.getDecoder().decode(command.removePrefix("sh -c \"echo ").substringBefore(" | base64 -d"))).startsWith(script))
    }
}
