package com.phoneuse.voice

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Read only transcription events. PCM never enters a decoder or the call's phase machine. */
internal class LiveTranscript {
    private val output = StringBuilder()

    fun read(content: JsonObject, suppressed: Boolean = false): String? {
        if (suppressed || content["interrupted"]?.jsonPrimitive?.booleanOrNull == true) {
            output.clear()
        } else {
            val text = content["outputTranscription"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
            if (!text.isNullOrEmpty()) {
                // Gemini streams deltas. A growing snapshot repeats the entire prefix.
                if (output.isNotEmpty() && text.startsWith(output)) output.clear()
                output.append(text)
            }
        }
        if (content["turnComplete"]?.jsonPrimitive?.booleanOrNull != true) return null
        return output.toString().trim().also { output.clear() }
    }

    fun reset() { output.clear() }
}

internal fun textOutputRefused(message: String): Boolean {
    val reason = message.lowercase()
    return Regex("""\btext\b""").containsMatchIn(reason) && ("modalit" in reason || "output" in reason || "audio" in reason) &&
        listOf("unsupported", "not supported", "does not support", "invalid", "only supports",
            "only supported", "must be", "not allowed", "not available")
            .any { it in reason }
}
