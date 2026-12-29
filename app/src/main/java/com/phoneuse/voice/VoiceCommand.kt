package com.phoneuse.voice

/** Main-thread state. Only final recognition results may enter this window. */
internal class VoiceCommand {
    private var until = -1L
    private var last = ""
    private var sentAt = 0L

    fun cancel() { until = -1L }

    fun accept(words: String, now: Long): String? {
        val compact = Hotword.compact(words)
        val prefix = prefixes.firstOrNull { compact.startsWith(it) }
        val armed = now <= until
        cancel()
        if (prefix == null && !armed) return null
        if (prefix == compact) {
            until = now + 7_000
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
        private val prefixes = Hotword.PHRASES.flatMap { listOf(it, "하이$it", "hi$it") }
            .sortedByDescending { it.length }
        private val ending = Regex("(줘|주세요|줄래|줄래요|해봐|해봐요|보내|열어|틀어|찾아|알려|검색해|실행해|취소해|멈춰|중지해|예약해|보여줘)(요)?$")
    }
}
