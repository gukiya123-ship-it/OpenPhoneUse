package com.phoneuse.security

import android.content.Context
import java.security.MessageDigest

/**
 * Where [SecureVault] keeps its sealed strings. The app uses a private SharedPreferences file; tests use a map.
 * Only sealed values ever reach it: the vault seals everything with [SecretBox] before it writes.
 */
interface VaultStorage {
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun remove(key: String)
    fun keys(): Set<String>
}

/** A private SharedPreferences file for the vault (MODE_PRIVATE, not backed up). */
class PrefsVaultStorage(context: Context) : VaultStorage {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun get(key: String): String? = prefs.getString(key, null)

    override fun put(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    override fun keys(): Set<String> = prefs.all.keys.toSet()

    private companion object {
        const val FILE = "phoneuse_vault"
    }
}

/**
 * The encrypted vault: the device's lock PIN and the small secrets the user chooses to keep here (a Wi-Fi password,
 * an account number, a locker code). Every value is sealed by [SecretBox] — AES-256-GCM with a non-exportable
 * AndroidKeyStore key, the same protection `EncryptedSharedPreferences` uses — and the PIN is only ever read back
 * to type it on the lock screen. Nothing in this class logs, and no plain value is written anywhere.
 *
 * The device PIN is kept encrypted (not hashed) on purpose: unlocking needs the digits themselves to press them on
 * the keypad. It is compared in constant time, and it never leaves the phone.
 */
class SecureVault(private val storage: VaultStorage, private val crypto: SecretBox) {
    constructor(context: Context) : this(PrefsVaultStorage(context), KeystoreSecretBox(KEY_ALIAS))

    fun hasPin(): Boolean = storage.get(PIN_KEY) != null

    /** The stored device PIN, or null when none is set or the keystore can no longer open it. */
    fun pin(): String? = storage.get(PIN_KEY)?.let { crypto.open(it) }?.takeIf { validPin(it) }

    /** Stores [pin]. Refuses anything but 4 to 8 digits: a lock screen PIN the app could actually type. */
    fun setPin(pin: String) {
        require(validPin(pin)) { "a device PIN is 4 to 8 digits" }
        storage.put(PIN_KEY, crypto.seal(pin))
    }

    fun verifyPin(pin: String): Boolean {
        val stored = pin() ?: return false
        return MessageDigest.isEqual(stored.toByteArray(Charsets.UTF_8), pin.toByteArray(Charsets.UTF_8))
    }

    fun clearPin() {
        storage.remove(PIN_KEY)
    }

    /** Adds or replaces an item. [value] is sealed; only its name is stored in the clear. */
    fun putItem(name: String, value: String) {
        val clean = name.replace(Regex("\\s+"), " ").trim()
        require(clean.isNotEmpty() && clean.length <= MAX_NAME) { "a vault item needs a name" }
        require(value.isNotEmpty()) { "an empty value is not stored" }
        storage.put(ITEM_PREFIX + clean, crypto.seal(value.take(MAX_VALUE)))
    }

    fun item(name: String): String? = storage.get(ITEM_PREFIX + name.trim())?.let { crypto.open(it) }

    fun removeItem(name: String) {
        storage.remove(ITEM_PREFIX + name.trim())
    }

    /** The item names, alphabetically; unreadable entries (key reset) are left out. */
    fun itemNames(): List<String> = storage.keys()
        .filter { it.startsWith(ITEM_PREFIX) }
        .map { it.removePrefix(ITEM_PREFIX) }
        .filter { storage.get(ITEM_PREFIX + it)?.let { s -> crypto.open(s) } != null }
        .sorted()

    fun clearAll() {
        storage.keys().toTypedArray().forEach { storage.remove(it) }
    }

    companion object {
        const val PIN_KEY = "pin"
        const val ITEM_PREFIX = "item:"
        const val MAX_NAME = 40
        const val MAX_VALUE = 500

        /** A lock-screen PIN is 4 to 8 ASCII digits; anything else would not be typed on the keypad. */
        fun validPin(pin: String): Boolean = pin.matches(Regex("[0-9]{4,8}"))

        private const val KEY_ALIAS = "phoneuse_vault"
    }
}
