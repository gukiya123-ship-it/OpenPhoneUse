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

    @Test
    fun patternIsStoredSealedAndChecked() {
        val (storage, vault) = vault()
        assertFalse(vault.hasPattern())
        assertNull(vault.pattern())
        assertEquals(UnlockMethod.NONE, vault.method())
        vault.setPattern("0482")
        assertEquals("0482", vault.pattern())
        assertTrue(vault.hasPattern())
        assertTrue(vault.verifyPattern("0482"))
        assertFalse(vault.verifyPattern("0483"))
        assertFalse(vault.verifyPattern("048"))
        assertEquals(UnlockMethod.PATTERN, vault.method())
        assertTrue(vault.hasUnlock())
        // Never the plain pattern on disk, only the sealed value.
        assertFalse(storage.values.any { (key, value) -> key != SecureVault.METHOD_KEY && "0482" in value })
        assertEquals("2840", storage.values[SecureVault.PATTERN_KEY]?.removePrefix("v1:"))
    }

    @Test
    fun onlyRealPatternsAreStored() {
        val (_, vault) = vault()
        for (bad in listOf("", "012", "0012", "0129", "0123456789", "0123a")) {
            try {
                vault.setPattern(bad)
                throw AssertionError("accepted $bad")
            } catch (e: IllegalArgumentException) {
                // the vault refuses anything a 3×3 lock screen would refuse
            }
        }
        vault.setPattern("012345678")
        assertTrue(vault.verifyPattern("012345678"))
    }

    @Test
    fun theChosenMethodDecidesWhatAnUnlockReads() {
        val (storage, vault) = vault()
        vault.setPin("1234")
        assertEquals(UnlockMethod.PIN, vault.method())
        // A pattern replaces the PIN as the method, and the PIN is kept for later.
        vault.setPattern("0482")
        assertEquals(UnlockMethod.PATTERN, vault.method())
        assertTrue(vault.hasPin())
        vault.setMethod(UnlockMethod.PIN)
        assertEquals(UnlockMethod.PIN, vault.method())
        // Removing the method in use falls back to the other credential if one is saved.
        vault.clearPin()
        assertEquals(UnlockMethod.PATTERN, vault.method())
        vault.clearPattern()
        assertEquals(UnlockMethod.NONE, vault.method())
        assertFalse(vault.hasUnlock())
        // A vault written before there was a choice needs no method to be read.
        storage.put(SecureVault.PIN_KEY, "v1:4321")
        assertEquals(UnlockMethod.PIN, vault.method())
        assertTrue(vault.hasUnlock())
    }
}
