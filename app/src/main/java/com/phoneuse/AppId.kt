package com.phoneuse

/**
 * This build's own application id (`com.phoneuse.kr`), the one value the code needs where it compares a package name
 * with itself: the app's own windows (never read, never operated), its own notifications, and the guides it records.
 *
 * It is read from [BuildConfig] instead of a literal, so a build installed beside another OpenPhoneUse (a different
 * applicationId) still recognises itself and not the other app.
 */
object AppId {
    @JvmField
    val PACKAGE: String = BuildConfig.APPLICATION_ID

    /** The app's display name, as the launcher shows it (strings.xml app_name). */
    const val NAME = "폰유즈"
}
