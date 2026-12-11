package com.phoneuse.ui.accessibility

import android.content.Context
import android.content.SharedPreferences

/** Where a tap on "open the accessibility settings" has to go first. */
enum class AccessibilityStep {
    /** The user has not agreed to [AccessibilityDisclosure.VERSION]: show it, then go on. */
    SHOW_DISCLOSURE,

    /** They agreed: straight to the system screen. */
    OPEN_SETTINGS,
}

/** The guard between a tap and the system accessibility screen; plain JVM so it is unit tested. */
object AccessibilityGate {
    fun step(agreed: Boolean): AccessibilityStep =
        if (agreed) AccessibilityStep.OPEN_SETTINGS else AccessibilityStep.SHOW_DISCLOSURE

    fun step(agreedVersion: Int, version: Int = AccessibilityDisclosure.VERSION): AccessibilityStep =
        step(agreedVersion >= version)
}

/** The user's answer, kept across launches. [version] is 0 while they have never agreed. */
interface ConsentStore {
    fun version(): Int
    fun write(version: Int)
}

/** [ConsentStore] on this app's own preferences; the small prefs file beside the settings DataStore. */
class PrefsConsentStore(private val prefs: SharedPreferences) : ConsentStore {
    override fun version(): Int = prefs.getInt(KEY_VERSION, 0)

    override fun write(version: Int) {
        prefs.edit().putInt(KEY_VERSION, version).apply()
    }

    private companion object {
        const val KEY_VERSION = "agreed_version"
    }
}

/**
 * Reading and recording the answer to the prominent disclosure. Agreement is per
 * [AccessibilityDisclosure.VERSION]: a rewritten disclosure is asked again once.
 */
object AccessibilityConsent {
    private const val PREFS = "accessibility_disclosure"

    fun store(context: Context): ConsentStore =
        PrefsConsentStore(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE))

    fun agreed(store: ConsentStore): Boolean = AccessibilityGate.step(store.version()) == AccessibilityStep.OPEN_SETTINGS

    fun agreed(context: Context): Boolean = agreed(store(context))

    /** Records agreement to the current text and returns the version written. */
    fun agree(store: ConsentStore): Int {
        store.write(AccessibilityDisclosure.VERSION)
        return AccessibilityDisclosure.VERSION
    }

    fun agree(context: Context): Int = agree(store(context))

    /** Forget the answer, so the next trip to the settings screen shows the disclosure again. */
    fun forget(store: ConsentStore) = store.write(0)
}
