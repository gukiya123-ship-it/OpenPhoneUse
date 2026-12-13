package com.phoneuse.voice

import com.phoneuse.i18n.tr

/**
 * The voices the Gemini Live API ships for speech: the names the setup frame accepts and a word about how each one
 * sounds. The list is the API's own set (Aoede, Kore, Puck, Charon, Fenrir, Leda, Orus, Zephyr), kept in one place so
 * Settings and the call agree on what may be chosen and so a saved name that is no longer offered falls back to the
 * default instead of failing the setup frame.
 */
object LiveVoices {
    data class Voice(val name: String, val korean: String, val english: String)

    val all: List<Voice> = listOf(
        Voice("Aoede", "부드럽고 밝은 여성", "Bright, light"),
        Voice("Kore", "차분하고 단단한 여성", "Calm, firm"),
        Voice("Zephyr", "산들바람처럼 가벼운 여성", "Airy, light"),
        Voice("Leda", "젊고 또렷한 여성", "Youthful, clear"),
        Voice("Puck", "밝고 장난기 있는 남성", "Playful, upbeat"),
        Voice("Charon", "낮고 차분한 남성", "Deep, calm"),
        Voice("Fenrir", "힘 있고 굵은 남성", "Strong, gravelly"),
        Voice("Orus", "단단하고 신뢰감 있는 남성", "Steady, assured"),
    )

    val names: Set<String> get() = all.map { it.name }.toSet()

    /** Aoede: the voice this app has always used, so an install that never chose one sounds the same. */
    const val DEFAULT = "Aoede"

    fun label(name: String): String {
        val v = all.firstOrNull { it.name == name } ?: all.first()
        return tr("${v.name} · ${v.english}", "${v.name} · ${v.korean}")
    }

    fun coerce(name: String?): String = name?.takeIf { it in names } ?: DEFAULT
}
