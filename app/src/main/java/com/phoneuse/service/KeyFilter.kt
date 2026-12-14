package com.phoneuse.service

/**
 * The key-event filter the accessibility service asks for — what lets the two volume keys open the voice sheet.
 *
 * v0.0.55 put `flagRequestFilterKeyEvents` in the service's manifest, so from then on **every** key press of the
 * phone went through this app's accessibility service before reaching the app being typed into: on a phone that is
 * held and typed on all day that is a visible delay ("그냥 순수 속도가 느려졌어", v0.0.57). The manifest no longer
 * asks for it; the service sets it at runtime, and only while the chord is switched on (Settings › 화면 및 음성 ›
 * 볼륨키로 부르기). Pure ints, so the flag dance is unit-tested without Android.
 */
object KeyFilter {
    /**
     * `AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS`, written out because the value is part of the platform
     * ABI (API 18) and reading the constant through the stub class would not work in a JVM test.
     */
    const val FLAG = 0x00000008

    /** [flags] with the key filter on or off; the other flags are untouched. */
    fun with(flags: Int, on: Boolean): Int = if (on) flags or FLAG else flags and FLAG.inv()

    fun enabled(flags: Int): Boolean = flags and FLAG != 0
}
