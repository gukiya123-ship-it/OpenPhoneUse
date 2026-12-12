package com.phoneuse.share

import android.content.Intent
import com.phoneuse.i18n.tr

/** What another app handed over with Share: its words, a link inside them, how many pictures came along. */
data class SharedContent(val text: String, val subject: String? = null, val images: Int = 0) {
    /** The first http(s) address in the text, if there is one: a shared post is usually a link. */
    val link: String? get() = ShareIntents.link(text)
}

/** What Daisy does with a share. [ASK] leaves the text in the field as it is. */
enum class ShareAction(val wire: String) {
    SUMMARY("summary"),
    COMPARE("compare"),
    EVENT("event"),
    REPLY("reply"),
    ASK("ask"),
    ;

    /** The chip's own words. */
    val label: String
        get() = when (this) {
            SUMMARY -> tr("Summarize", "요약")
            COMPARE -> tr("Compare prices", "최저가 비교")
            EVENT -> tr("Add to calendar", "일정 등록")
            REPLY -> tr("Draft a reply", "답장 초안")
            ASK -> tr("Just ask", "그냥 물어보기")
        }

    companion object {
        fun fromWire(s: String?): ShareAction? = entries.firstOrNull { it.wire == s }

        /** The actions offered for a share: pictures-only content has nothing to compare or schedule. */
        fun offered(content: SharedContent): List<ShareAction> =
            if (content.text.isBlank()) listOf(ASK) else entries.toList()
    }
}

/**
 * Share (안드로이드 공유하기) into Daisy: what an outside app sent, and the request a chosen chip starts.
 *
 * Only the words and the picture count are kept, and the pictures are read by the app's own loader when the request
 * starts; nothing is uploaded by this step. The request is started the same way a typed message is, so the run's own
 * rules (third-party text, confirmations) apply exactly as if the user had typed what the app shared.
 */
object ShareIntents {
    /** Longest share kept: a whole article pasted in would push the screen out of the prompt. */
    const val MAX_TEXT = 4_000

    /** [intent] as a share, or null when it is not one (or carries nothing). */
    fun read(intent: Intent?): SharedContent? {
        if (intent == null) return null
        val action = intent.action ?: return null
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return null
        val type = intent.type.orEmpty()
        val text = (intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString())
            ?.trim()?.take(MAX_TEXT)
            .orEmpty()
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim()?.take(200)
        val images = when {
            action == Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<android.net.Uri>(Intent.EXTRA_STREAM)?.size ?: 0
            intent.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM) != null -> 1
            type.startsWith("image/") -> 1
            else -> 0
        }
        if (text.isBlank() && images == 0) return null
        return SharedContent(text, subject?.takeIf { it.isNotEmpty() && it != text }, images)
    }

    /**
     * The request [action] starts for [content]: the user's own words first, so the run reads the intent the same way
     * it reads a typed message, then the shared words under a marked block so the model can tell where the app's text
     * starts (and never mistakes it for the user's instruction).
     */
    fun prompt(action: ShareAction, content: SharedContent): String {
        val head = when (action) {
            ShareAction.SUMMARY -> tr(
                "Summarize what was shared: the key points, and anything I have to do.",
                "공유한 내용을 요약해 줘: 핵심과 내가 해야 할 일만.",
            )
            ShareAction.COMPARE -> tr(
                "Find this on the web and compare the prices and conditions. Show a result card with the links, so I can open one.",
                "공유한 내용으로 웹에서 최저가와 조건을 비교해 줘. 링크가 있는 결과 카드로 보여 줘서 바로 열 수 있게.",
            )
            ShareAction.EVENT -> tr(
                "Add what was shared to my calendar: read the date, time and place from it, and show the event before saving.",
                "공유한 내용에서 날짜·시간·장소를 읽어 내 캘린더에 등록해 줘. 저장 전에 미리 보여 줘.",
            )
            ShareAction.REPLY -> tr(
                "Draft a reply to what was shared, in my tone. Do not send it: show me the draft first.",
                "공유한 내용에 답장 초안을 써 줘. 보내지는 말고 초안만 보여 줘.",
            )
            ShareAction.ASK -> ""
        }
        val body = buildString {
            if (head.isNotEmpty()) append(head)
            content.subject?.takeIf { it != content.text }?.let { append(if (isEmpty()) "" else "\n").append(it) }
            if (content.text.isNotBlank()) {
                if (isNotEmpty()) append("\n\n")
                append("[공유한 내용]\n").append(content.text)
            }
            if (content.images > 0) {
                if (isNotEmpty()) append("\n")
                append(tr("[with ${content.images} picture(s)]", "[사진 ${content.images}장 포함]"))
            }
        }
        return body.trim().take(MAX_TEXT + 500)
    }

    /** The first http(s) address in [text], as a person pasted it (no trailing punctuation of the sentence). */
    fun link(text: String): String? = LINK.find(text)?.value?.trimEnd('.', ',', ')', ']', '\u3002')

    private val LINK = Regex("""https?://\S+""")
}
