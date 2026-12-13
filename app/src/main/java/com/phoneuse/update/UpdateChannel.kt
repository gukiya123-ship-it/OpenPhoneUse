package com.phoneuse.update

import com.phoneuse.BuildConfig

/**
 * Which kind of build this is, for updates. A build made for the owner has the model server's key and the Gemini live
 * key compiled in (BuildConfig); the public releases on GitHub carry none. Installing a public APK over a personal
 * build would wipe those keys, so the automatic updater never replaces a personal build on its own — only the owner,
 * who knows the keys, downloads a public build by hand.
 */
object UpdateChannel {
    /** True when this build carries an embedded key (BuildConfig, or the packaged assets file; see PersonalSeed). */
    fun personal(
        cheaperKey: String = BuildConfig.CHEAPERINFERENCE_KEY.ifBlank { com.phoneuse.app.PersonalSeed.get("cheaperinference.apiKey") },
        geminiKey: String = BuildConfig.GEMINI_LIVE_KEY.ifBlank { com.phoneuse.app.PersonalSeed.get("gemini.apiKey") },
    ): Boolean = cheaperKey.isNotBlank() || geminiKey.isNotBlank()

    /**
     * Whether [release] may be installed on this build. A personal build carries the owner's keys, so it may only
     * install a build from its own channel (a [AppRelease] read from the personal JSON has no release page); a public
     * GitHub release has one and would replace the keys with a keyless APK.
     */
    fun installable(release: AppRelease, personal: Boolean = personal()): Boolean =
        !personal || release.pageUrl == null

    /** The one line the update card shows on a personal build. */
    fun personalNote(korean: Boolean, personal: Boolean = personal()): String? = if (!personal) null else if (korean) {
        "개인용 키 내장 빌드예요 · 공개 릴리스로 자동 덮어쓰지 않아요"
    } else {
        "Personal build with keys built in · public releases are never installed over it automatically"
    }
}
