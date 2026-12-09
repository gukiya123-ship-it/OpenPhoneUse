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

/** How the phone's own lock screen is opened by a scheduled task. [NONE] means nothing is saved. */
enum class UnlockMethod { NONE, PIN, PATTERN }

/**
 * The encrypted vault: how the phone's lock screen is unlocked (a PIN or a pattern) and the small secrets the user
 * chooses to keep here (a Wi-Fi password, an account number, a locker code). Every value is sealed by [SecretBox] —
 * AES-256-GCM with a non-exportable AndroidKeyStore key, the same protection `EncryptedSharedPreferences` uses —
 * and the PIN or pattern is only ever read back to enter it on the lock screen. Nothing in this class logs, and no
 * plain value is written anywhere.
 *
 * The PIN and the pattern are kept encrypted (not hashed) on purpose: unlocking needs the digits themselves to press
 * them on the keypad, or the dots to draw them. Both are compared in constant time, and neither leaves the phone.
 */
class SecureVault(private val storage: VaultStorage, private val crypto: SecretBox) {
    constructor(context: Context) : this(PrefsVaultStorage(context), KeystoreSecretBox(KEY_ALIAS))

    fun hasPin(): Boolean = storage.get(PIN_KEY) != null

    /** The stored device PIN, or null when none is set or the keystore can no longer open it. */
    fun pin(): String? = storage.get(PIN_KEY)?.let { crypto.open(it) }?.takeIf { validPin(it) }

    /** Stores [pin] and makes a PIN the unlock method. Refuses anything but 4 to 8 digits: a PIN the app could type. */
    fun setPin(pin: String) {
        require(validPin(pin)) { "a device PIN is 4 to 8 digits" }
        storage.put(PIN_KEY, crypto.seal(pin))
        setMethod(UnlockMethod.PIN)
    }

    fun verifyPin(pin: String): Boolean {
        val stored = pin() ?: return false
        return MessageDigest.isEqual(stored.toByteArray(Charsets.UTF_8), pin.toByteArray(Charsets.UTF_8))
    }

    fun clearPin() {
        storage.remove(PIN_KEY)
        if (storedMethod() == UnlockMethod.PIN) storage.remove(METHOD_KEY)
    }

    fun hasPattern(): Boolean = pattern() != null

    /** The stored 3×3 pattern as 0-based points (see [PatternLock]), or null when none is set or unreadable. */
    fun pattern(): String? = storage.get(PATTERN_KEY)?.let { crypto.open(it) }?.takeIf { PatternLock.valid(it) }

    /** Stores [pattern] and makes a pattern the unlock method. Refuses anything the lock screen would not accept. */
    fun setPattern(pattern: String) {
        require(PatternLock.valid(pattern)) { "a pattern is 4 to 9 distinct dots on a 3 by 3 grid" }
        storage.put(PATTERN_KEY, crypto.seal(pattern))
        setMethod(UnlockMethod.PATTERN)
    }

    fun verifyPattern(pattern: String): Boolean {
        val stored = pattern() ?: return false
        return MessageDigest.isEqual(stored.toByteArray(Charsets.UTF_8), pattern.toByteArray(Charsets.UTF_8))
    }

    fun clearPattern() {
        storage.remove(PATTERN_KEY)
        if (storedMethod() == UnlockMethod.PATTERN) storage.remove(METHOD_KEY)
    }

    /**
     * How the phone is unlocked: the method the user last chose, or — for a vault written before there was a choice
     * — the one credential it holds. [UnlockMethod.NONE] means nothing is saved, so a secure lock is not tried.
     */
    fun method(): UnlockMethod = storedMethod() ?: when {
        pattern() != null -> UnlockMethod.PATTERN
        pin() != null -> UnlockMethod.PIN
        else -> UnlockMethod.NONE
    }

    /** Chooses the unlock method among the credentials already saved; see [setPin] and [setPattern]. */
    fun setMethod(method: UnlockMethod) {
        storage.put(METHOD_KEY, crypto.seal(method.name))
    }

    /** Whether a secure lock could be opened at all: a PIN or a pattern is saved and chosen. */
    fun hasUnlock(): Boolean = when (method()) {
        UnlockMethod.PIN -> pin() != null
        UnlockMethod.PATTERN -> pattern() != null
        UnlockMethod.NONE -> false
    }

    private fun storedMethod(): UnlockMethod? = storage.get(METHOD_KEY)?.let { crypto.open(it) }
        ?.let { name -> UnlockMethod.entries.firstOrNull { it.name == name } }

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
        const val PATTERN_KEY = "pattern"
        const val METHOD_KEY = "unlock_method"
        const val ITEM_PREFIX = "item:"
        const val MAX_NAME = 40
        const val MAX_VALUE = 500

        /** A lock-screen PIN is 4 to 8 ASCII digits; anything else would not be typed on the keypad. */
        fun validPin(pin: String): Boolean = pin.matches(Regex("[0-9]{4,8}"))

        private const val KEY_ALIAS = "phoneuse_vault"
    }
}
