package com.phoneuse.voice

import com.phoneuse.i18n.tr

/**
 * What the wake word is doing right now.
 *
 * Settings and the permanent notification show this one line, because a wake word that is silent for a reason
 * looks exactly like one that did not hear you: the phone's own assistant holding the microphone, a recognizer
 * that keeps failing, an activity the system refused to open. [detail] carries the recognizer's own error for the
 * engine rows, so the screen can say what the phone said.
 */
/**
 * The rules behind the wake word's state line, kept pure so the transitions can be checked on the JVM (v0.0.86).
 *
 * v0.0.85 실기기 bug: the notification sat at "켜는 중…" (STARTING) from 17:25 to 17:33 while the service had long
 * moved on to APP_OPEN / listening — the notification was only ever refreshed with `NotificationManager.notify()`,
 * which left the foreground-service notification untouched on the phone. The line now always follows [HotwordStatus]
 * (see `HotwordService.pushNotification`), STARTING is left as soon as the first [idle] / listening look happens, and a
 * session that never becomes ready is reported as an engine error instead of waiting forever.
 */
object HotwordStatusRule {

    /** What the line says while the microphone is closed on purpose. */
    fun idle(settingOn: Boolean, hasMic: Boolean, appInFront: Boolean): HotwordStatus.Kind = when {
        !settingOn -> HotwordStatus.Kind.OFF
        !hasMic -> HotwordStatus.Kind.NO_PERMISSION
        appInFront -> HotwordStatus.Kind.APP_OPEN
        else -> HotwordStatus.Kind.MIC_BUSY
    }

    /** Before the first look at the conditions: the service is up and deciding. */
    fun starting(): HotwordStatus.Kind = HotwordStatus.Kind.STARTING

    /** Once the microphone is ours and the recognizer has been told to listen. */
    fun listening(): HotwordStatus.Kind = HotwordStatus.Kind.LISTENING

    /** A session asked to listen that has not heard "ready" within the timeout: a dead engine, not a listener. */
    fun neverBecameReady(ready: Boolean, kind: HotwordStatus.Kind, sinceMs: Long, nowMs: Long, timeoutMs: Long): Boolean =
        !ready && kind == HotwordStatus.Kind.LISTENING && nowMs - sinceMs >= timeoutMs
}

data class HotwordStatus(val kind: Kind, val detail: String = "") {

    enum class Kind {
        /** Switched off in Settings (or the service is not up). */
        OFF,
        STARTING,
        LISTENING,

        /** Nothing to wake while a screen of the app itself is in front. */
        APP_OPEN,

        /** A call, another app's recording or the app's own microphone: the mic is not ours right now. */
        MIC_BUSY,

        /** The recognizer keeps failing, with its error. */
        ENGINE_ERROR,

        /** No recognizer on the phone can listen in Korean. */
        NO_ENGINE,
        NO_PERMISSION,

        /** The phrase was heard but the sheet could not open by itself (a background start the system refused). */
        CANNOT_OPEN,
        ;

        /** True only where the phrase can actually be heard. */
        val hearing: Boolean get() = this == LISTENING
    }

    /** The line shown in Settings and in the notification. */
    fun text(): String = when (kind) {
        Kind.OFF -> tr("Off", "꺼져 있어요")
        Kind.STARTING -> tr("Starting…", "켜는 중…")
        Kind.LISTENING -> tr("Hearing \"${Hotword.SPOKEN_EN}\"", "\"${Hotword.SPOKEN}\"를 듣고 있어요")
        Kind.APP_OPEN -> tr("Waiting · Daisy is on screen", "앱 화면을 보는 동안은 쉬어요")
        Kind.MIC_BUSY -> tr("The microphone is in use by another app", "다른 앱이 마이크를 쓰고 있어요")
        Kind.ENGINE_ERROR ->
            if (detail.isBlank()) tr("Speech recognizer error", "음성 인식기 오류")
            else tr("Speech recognizer error: $detail", "음성 인식기 오류: $detail")
        Kind.NO_ENGINE -> tr("No speech recognizer that listens in Korean", "한국어로 들을 인식기가 없어요")
        Kind.NO_PERMISSION -> tr("Microphone permission is needed", "마이크 권한이 필요해요")
        Kind.CANNOT_OPEN -> tr(
            "Heard it, but the sheet could not open · allow Display over other apps",
            "들었지만 창을 못 열었어요 · '다른 앱 위에 표시'를 허용해 주세요",
        )
    }
}
