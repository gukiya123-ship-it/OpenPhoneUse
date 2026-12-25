package com.phoneuse.update

import com.phoneuse.BuildConfig

/**
 * Which kind of build this is, for updates.
 *
 * v0.0.84 (the owner: "모두 다 내가 까는 앱들은 자동업뎃 기본이야"): a personal build's keys are seeded into the app's
 * own settings on first launch ([com.phoneuse.app.AppGraph]) and the update APK is signed with the same fixed fork
 * key and has the same package, so installing the newest public (keyless) release over a personal build keeps the
 * saved keys. The automatic updater therefore takes the public GitHub release on every build, personal included —
 * the owner never has to fetch an APK by hand. Only the APK that *carries* the compiled-in keys stays off public
 * links: it sits in the owner's Drive as an owner-only file.
 */
object UpdateChannel {
    /** True when this build carries an embedded key (BuildConfig, or the packaged assets file; see PersonalSeed). */
    fun personal(
        cheaperKey: String = BuildConfig.CHEAPERINFERENCE_KEY.ifBlank { com.phoneuse.app.PersonalSeed.get("cheaperinference.apiKey") },
        geminiKey: String = BuildConfig.GEMINI_LIVE_KEY.ifBlank { com.phoneuse.app.PersonalSeed.get("gemini.apiKey") },
    ): Boolean = cheaperKey.isNotBlank() || geminiKey.isNotBlank()

    /**
     * Whether [release] may be installed on this build. Both channels are installable: the public GitHub release
     * carries no keys but keeps the ones saved in settings (same package, same signing key), and the personal
     * channel's release is the owner's own keyed build.
     */
    fun installable(release: AppRelease, personal: Boolean = personal()): Boolean = true

    /** The one line the update card shows on a personal build. */
    fun personalNote(korean: Boolean, personal: Boolean = personal()): String? = if (!personal) null else if (korean) {
        "개인용 키 내장 빌드예요 · 업데이트해도 저장된 키는 그대로 유지돼요"
    } else {
        "Personal build with keys built in · updates keep the keys saved in the app"
    }
}
