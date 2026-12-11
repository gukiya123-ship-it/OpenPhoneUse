package com.phoneuse.voice

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Typeless-style cleanup of a dictation, the parts that hold no Android: whether a take is worth cleaning, the
 * request that asks for it, and the rule that decides what the answer may become.
 *
 * A speech recognizer writes what it heard, fillers and all ("어 그 저기 내일, 아니 모레 시간 돼?"). Before those
 * words reach the input field, [VoiceRecognizer] has a fast model on the key the app already has rewrite them as one
 * clean sentence — the speaker's own correction applied, spacing and typos fixed — and nothing else: the words may
 * not be answered, explained, shortened or added to. [VoicePolish.result] is the guard: an answer that grew far
 * beyond the sentence, came back blank, or is not a sentence at all is dropped and the words as heard are used.
 */
data class PolishConfig(
    /** Settings › 음성 후처리 보정. Off: the words go to the input field exactly as recognised. */
    val enabled: Boolean = true,
    /** The OpenAI-compatible server the key belongs to, ending with a slash (see CompatibleEndpoints). */
    val baseUrl: String = SttModels.DEFAULT_BASE,
    val model: String = VoicePolish.MODEL,
    val key: String = "",
) {
    /** True when a take can be cleaned: the setting is on, and a key and a model are saved. */
    val usable: Boolean get() = enabled && key.isNotBlank() && model.isNotBlank()
}

object VoicePolish {
    /** The fast, free model the cleanup runs on with a CheaperInference key. */
    const val MODEL = "muse-ember-1.1"

    /**
     * How long the cleanup may take before the words as heard are used. It sits between the stop button and the text
     * appearing in the field, so it is short: on the user's phone a clean take comes back in two to three seconds, and
     * a request that needs longer than this is not worth the wait.
     */
    const val TIMEOUT_MS = 4_500L

    /** A dictation longer than this is left as it is: the request would take longer than the words are worth. */
    const val MAX_CHARS = 600

    /**
     * Words up to this length go straight in: a short take ("응", "카톡 열어줘") is already what the user meant, and
     * the round trip would only put a pause between the stop and the words. Longer ones are shown as recognised and
     * tidied in the background, so the field is never waiting on the model.
     */
    const val SHORT_MAX = 20

    /** Fillers that make even a one-word take worth a look ("어…", "음"). */
    private val FILLERS = listOf("어", "음", "그", "저기", "약간", "뭐", "uh", "um", "er", "ah", "hmm")

    /** A label a chat model likes to put in front of its answer; the sentence follows it. */
    private val LABEL = Regex(
        "^(?:다듬은 문장|다듬어진 문장|정리된 문장|수정된 문장|교정된 문장|정리 결과|출력|결과|" +
            "cleaned(?: sentence)?|corrected(?: sentence)?|result|output|sentence)\\s*[:：]\\s*",
        RegexOption.IGNORE_CASE,
    )

    private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Whether [text] is worth a request: two words or more, a long single word, or a filler on its own. A short word
     * ("응", "카톡") is already what the user meant, and the round trip would only delay it.
     */
    /** True when [text] is long enough that cleaning it is worth a background request (see [SHORT_MAX]). */
    fun needsModel(text: String): Boolean = text.trim().length > SHORT_MAX && shouldPolish(text)

    fun shouldPolish(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.length < 2 || trimmed.length > MAX_CHARS) return false
        if (trimmed.none { it.isLetterOrDigit() }) return false
        val words = trimmed.split(WHITESPACE).count { it.isNotBlank() }
        if (words >= 2) return true
        return trimmed.length >= 12 || FILLERS.any { trimmed.equals(it, ignoreCase = true) }
    }

    /**
     * The instruction. Every sentence here exists to keep the model from doing anything but cleaning: it must not
     * answer the dictation (a question spoken into the field is a question to keep), must not translate it, and must
     * not touch a name, an app name or a number.
     */
    fun systemPrompt(): String = buildString {
        append("You clean up dictated speech before it goes into a text field. The transcript below was produced by ")
        append("speech recognition from one utterance.\n")
        append("Rules:\n")
        append("1. Remove filler words and stutters (Korean 어, 음, 그, 저기, 약간 and English um, uh, you know), and ")
        append("apply the speaker's own corrections: if they said something and then corrected it, keep only the ")
        append("corrected part.\n")
        append("2. Fix spacing, punctuation and obvious recognition typos only as far as the sentence needs it. Do not ")
        append("rewrite it into a different sentence.\n")
        append("3. Never change the meaning, and never change names of people, companies, apps, places, or any number. ")
        append("Keep them exactly as the transcript spells them.\n")
        append("4. Do not answer, explain, translate, summarize, shorten, or comment. Do not add a greeting, a question, ")
        append("a label or any other text of your own. Never put a speaker label (Speaker 1:, 화자 1:) in the answer: ")
        append("the input field shows the sentence alone. If the transcript is a question or a command, it stays a ")
        append("question or a command.\n")
        append("5. Keep the speaker's language and tone, formal or casual, exactly as spoken.\n")
        append("6. If the transcript is already clean, return it unchanged.\n")
        append("Output only the cleaned sentence, with no quotes, labels or notes.")
    }

    /**
     * A label a dictation service or a chat model puts in front of a transcript ("Speaker 1:", "화자 1:"). It is
     * not something anyone said, so it never reaches the input field. The label comes in many shapes — `[Speaker 0]:`,
     * `(Speaker 1)`, `Speaker_0:`, `Speaker A:`, `Speaker 1 -`, `SPK 2`, `화자1)` — and every one of them is taken
     * off. A bare word with no number, colon, dash or bracket ("a Bluetooth speaker") is a word the user said and
     * stays.
     */
    private val SPEAKER_LABELS: List<Regex> = listOf(
        // A bracketed label, with or without a colon after it: [Speaker 0]:, (Speaker 1), （화자 2）
        Regex(
            "[\\[\\(（]\\s*(?:speaker|spk|화자|말하는\\s*사람)\\s*(?:[_\\s-]*[0-9a-z]{1,3})?\\s*[\\]\\)）]\\s*[:：\\-–—]?\\s*",
            RegexOption.IGNORE_CASE,
        ),
        // A label followed by a colon or a dash: Speaker 1:, Speaker_0:, Speaker A:, Speaker 1 -, 화자 1:
        Regex(
            "(?:^|(?<=\\s))(?:speaker|spk|화자|말하는\\s*사람)\\s*(?:[_\\s-]*[0-9a-z]{1,3})?\\s*(?::|：|[-–—])\\s*",
            RegexOption.IGNORE_CASE,
        ),
        // A label and its number on their own, no punctuation: Speaker 1, SPK 2, 화자1 (a line of its own)
        Regex(
            "(?:^|(?<=\\s))(?:speaker|spk|화자)\\s*[_\\s-]*\\d{1,2}(?=\\s|$)",
            RegexOption.IGNORE_CASE,
        ),
        // The same with a closing bracket only: 화자1), Speaker 2)
        Regex(
            "(?:^|(?<=\\s))(?:speaker|spk|화자)\\s*[_\\s-]*\\d{1,2}\\s*[\\)）]",
            RegexOption.IGNORE_CASE,
        ),
    )

    /** [text] with any speaker label taken off; the words themselves are untouched. */
    fun stripSpeakerLabels(text: String): String {
        if (text.isEmpty()) return text
        val hadLabel = text.contains("speaker", ignoreCase = true) || text.contains("spk", ignoreCase = true) ||
            text.contains("화자") || text.contains("말하는")
        if (!hadLabel) return text
        var out = text
        for (label in SPEAKER_LABELS) out = label.replace(out, " ")
        return out.replace(Regex("[ \\t]{2,}"), " ").replace(Regex("^[ \\t]+|[ \\t]+$", RegexOption.MULTILINE), "").trim()
    }

    /** Whether [text] still carries a speaker label (by any of the shapes above). */
    fun hasSpeakerLabel(text: String): Boolean = SPEAKER_LABELS.any { it.containsMatchIn(text) }

    /** The transcript, marked so the model reads it as text to clean and not as something to do. */
    fun userMessage(text: String): String = "Transcript:\n\"\"\"\n${text.trim()}\n\"\"\""

    /** The chat request as JSON; `temperature=0` keeps the same take cleaned the same way. */
    fun requestBody(config: PolishConfig, text: String): String = buildJsonObject {
        put("model", config.model)
        put("temperature", 0)
        put("stream", false)
        put(
            "messages",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("role", "system")
                        put("content", systemPrompt())
                    },
                )
                add(
                    buildJsonObject {
                        put("role", "user")
                        put("content", userMessage(text))
                    },
                )
            },
        )
    }.toString()

    /** `{base}/chat/completions`, whatever form the base URL was saved in. */
    fun url(baseUrl: String): String {
        var base = baseUrl.trim()
        if (base.isEmpty()) base = SttModels.DEFAULT_BASE
        if (!base.startsWith("http://") && !base.startsWith("https://")) base = "https://$base"
        base = base.trimEnd('/')
        if (base.endsWith("/chat/completions")) return base
        return "$base/chat/completions"
    }

    /** The cleaned sentence in an OpenAI-style chat answer; null when the answer carries none. */
    fun responseText(body: String): String? {
        val raw = body.trim()
        if (raw.isEmpty()) return null
        val root = runCatching { JSON.parseToJsonElement(raw) }.getOrNull() as? JsonObject ?: return null
        val choices = root["choices"] as? JsonArray ?: return null
        val first = choices.firstOrNull() as? JsonObject ?: return null
        val message = first["message"] as? JsonObject
        val content = (message?.get("content") as? JsonPrimitive)?.contentOrNull
        if (!content.isNullOrBlank()) return content
        return (first["text"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    }

    /**
     * The model's answer as one sentence: fences and labels off, quotes off, whitespace squeezed to single spaces.
     * Null when nothing usable is left.
     */
    fun clean(raw: String?): String? {
        var s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        // A fenced block is the answer wrapped by the model; only the words inside it matter.
        s = s.replace("```", " ")
        val lines = s.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null
        s = lines.joinToString(" ")
        s = LABEL.replace(s, "").trim()
        s = s.trim('"', '\'', '“', '”', '‘', '’', '「', '」', '『', '』', ' ', '\t')
        s = WHITESPACE.replace(s, " ")
        return s.takeIf { it.isNotBlank() }
    }

    /**
     * What goes into the input field: the cleaned sentence when it looks like the same sentence, the words as heard
     * otherwise. An answer that is blank, or that grew far beyond the dictation (an explanation, an answer to the
     * question, a summary), is not a cleanup and is thrown away.
     */
    fun result(original: String, raw: String?): String {
        val cleaned = clean(raw) ?: return original
        val limit = maxOf(original.trim().length * 2, original.trim().length + 24)
        if (cleaned.length > limit) return original
        return cleaned
    }

    private val WHITESPACE = Regex("\\s+")
}
