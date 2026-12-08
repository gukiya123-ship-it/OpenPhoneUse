package com.phoneuse.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecureVaultTest {
    /** A vault storage in memory: what would be written to SharedPreferences. */
    private class MapStorage : VaultStorage {
        val values = LinkedHashMap<String, String>()
        override fun get(key: String): String? = values[key]
        override fun put(key: String, value: String) {
            values[key] = value
        }

        override fun remove(key: String) {
            values.remove(key)
        }

        override fun keys(): Set<String> = values.keys.toSet()
    }

    /** Stands in for the Keystore box (which needs a device): reversible, and visibly not the plain text. */
    private class ReversingBox : SecretBox {
        override fun seal(plain: String): String = "v1:" + plain.reversed()

        override fun open(sealed: String): String? = if (sealed.startsWith("v1:")) sealed.removePrefix("v1:").reversed() else null
    }

    private fun vault() = MapStorage().let { storage -> storage to SecureVault(storage, ReversingBox()) }

    @Test
    fun pinIsStoredSealedAndChecked() {
        val (storage, vault) = vault()
        assertFalse(vault.hasPin())
        assertNull(vault.pin())
        vault.setPin("4821")
        assertTrue(vault.hasPin())
        assertEquals("4821", vault.pin())
        assertTrue(vault.verifyPin("4821"))
        assertFalse(vault.verifyPin("482"))
        assertFalse(vault.verifyPin("4822"))
        // Never the plain PIN on disk.
        assertFalse(storage.values.values.any { "4821" in it })
        assertEquals("1284", storage.values[SecureVault.PIN_KEY]?.removePrefix("v1:"))
    }

    @Test
    fun onlyFourToEightDigits() {
        val (_, vault) = vault()
        for (bad in listOf("123", "123456789", "12a4", "", "１２３４")) {
            try {
                vault.setPin(bad)
                throw AssertionError("accepted $bad")
            } catch (e: IllegalArgumentException) {
                // the vault refuses a PIN the keypad could not type
            }
        }
        vault.setPin("1234")
        vault.setPin("12345678")
        assertTrue(vault.verifyPin("12345678"))
    }

    @Test
    fun itemsAreSealedAndListedByName() {
        val (storage, vault) = vault()
        vault.putItem("  Wi-Fi  password ", "hunter2!")
        vault.putItem("Locker code", "918273")
        assertEquals(listOf("Locker code", "Wi-Fi password"), vault.itemNames())
        assertEquals("hunter2!", vault.item("Wi-Fi password"))
        assertEquals("918273", vault.item(" Locker code "))
        assertFalse(storage.values.values.any { "hunter2!" in it || "918273" in it })
        vault.removeItem("Locker code")
        assertEquals(listOf("Wi-Fi password"), vault.itemNames())
        // A value that cannot be opened (a key reset) is not listed as a broken entry.
        storage.put(SecureVault.ITEM_PREFIX + "Old", "not-a-v1-value")
        assertEquals(listOf("Wi-Fi password"), vault.itemNames())
    }

    @Test
    fun pinCanBeChangedAndEverythingCleared() {
        val (storage, vault) = vault()
        vault.setPin("1111")
        vault.setPin("2222")
        assertTrue(vault.verifyPin("2222"))
        assertFalse(vault.verifyPin("1111"))
        vault.putItem("a", "b")
        vault.clearPin()
        assertFalse(vault.hasPin())
        vault.clearAll()
        assertTrue(storage.values.isEmpty())
    }
}
