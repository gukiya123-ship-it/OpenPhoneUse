package com.phoneuse.voice

/** Main-thread state. Only final recognition results may enter this window. */
internal class VoiceCommand {
    private var until = -1L
    private var last = ""
    private var sentAt = 0L

    fun cancel() { until = -1L }

    /** Empty means wake-only. A late final may finish a phrase that began inside the window. */
    fun accept(words: String, now: Long, beganAt: Long = now): String? {
        val compact = Hotword.compact(words)
        val prefix = prefixes.firstOrNull { compact.startsWith(it) }
        val armed = until >= 0 && beganAt in (until - WINDOW_MS)..until && now - beganAt in 0L..12_000L
        cancel()
        if (prefix == null && !armed) return null
        if (prefix == compact) {
            until = now + WINDOW_MS
            return ""
        }
        var remaining = prefix?.length ?: 0
        val command = words.dropWhile {
            if (remaining == 0) false else {
                if (it.isLetterOrDigit()) remaining--
                true
            }
        }.trimStart { it.isWhitespace() || it in ",.!?~，。" }.trimEnd()
        val key = Hotword.compact(command)
        if (key.length !in 3..300 || !ending.containsMatchIn(key)) return null
        if (last == key && now - sentAt < 15_000) return null
        last = key
        sentAt = now
        return command
    }

    companion object {
        const val WINDOW_MS = 7_000L
        fun wakeOnly(words: String) = Hotword.compact(words) in prefixes
        private val prefixes = Hotword.PHRASES.flatMap { listOf(it, "하이$it", "hi$it") }
            .sortedByDescending { it.length }
        private val ending = Regex("(줘|주세요|줄래|해봐|보내|열어|틀어|찾아|알려|검색해|실행해|취소해|멈춰|중지해|예약해|저장해|계속해|읽어|보여|확인해)요?$")
    }
}
