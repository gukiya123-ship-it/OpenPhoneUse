package com.phoneuse.connectors

import android.content.Context
import android.content.Intent
import com.phoneuse.agent.ToolResult
import com.phoneuse.agent.UserGate
import com.phoneuse.i18n.tr
import com.phoneuse.model.ToolSpec
import com.phoneuse.phone.NotificationStore
import com.phoneuse.risk.RiskCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.phoneuse.agent.bool
import com.phoneuse.agent.int
import com.phoneuse.agent.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A connector that runs on the phone itself rather than on an MCP server (NAVER Mail over IMAP/SMTP, KakaoTalk by
 * its notifications). It offers its tools the way [GoogleTools] does: specs, names, and one call dispatcher.
 */
interface PhoneConnector {
    val specs: List<ToolSpec>
    val names: Set<String>
    suspend fun call(name: String, args: JsonObject, gate: UserGate): ToolResult
}

/**
 * NAVER Mail as tools: the inbox, one message, and sending with the account's own app password. Sending always asks
 * the user first — it leaves the phone in their name.
 */
class NaverMailTools(private val mail: () -> NaverMail?) : PhoneConnector {

    override val specs: List<ToolSpec> = listOf(
        spec(
            "naver_mail_recent",
            "The newest messages in the user's NAVER Mail inbox (connected with an app password): uid, from, subject, " +
                "date. newest first. Use naver_mail_read for the body.",
            "count" to "How many (default 10, at most 30).",
            "unread" to "true to list only unread mail.",
        ),
        spec("naver_mail_read", "Read one NAVER Mail message in full (from naver_mail_recent).", "uid" to "Message uid."),
        mailSpec(
            "naver_mail_send",
            "Send an email from the user's NAVER Mail. The app always asks the user to confirm first. Use it when the " +
                "user asks to send a mail (for example after reading their draft).",
            listOf("to", "body"),
            "to" to "Recipient address(es), comma separated.",
            "subject" to "Subject.",
            "body" to "Plain-text body.",
        ),
    )

    override val names: Set<String> = specs.mapTo(HashSet()) { it.name }

    override suspend fun call(name: String, args: JsonObject, gate: UserGate): ToolResult = try {
        val account = mail()?.takeIf { it.usable() }
            ?: return ToolResult(
                "ERROR: NAVER Mail is not connected. Add it in the app's Connectors screen (NAVER Mail › app password).",
                null, null, null,
            )
        when (name) {
            "naver_mail_recent" -> {
                val count = (args.int("count") ?: 10).coerceIn(1, 30)
                val unread = args.bool("unread") == true
                val found = withContext(Dispatchers.IO) { account.recent(count, unread) }
                if (found.isEmpty()) {
                    ToolResult(if (unread) "No unread mail." else "The inbox is empty.", null, null, null)
                } else {
                    ToolResult(
                        found.joinToString("\n") { "[${it.uid}] ${it.date} · ${it.from} · ${it.subject}" } +
                            "\n\nOpen one with naver_mail_read.",
                        null, null, null,
                    )
                }
            }
            "naver_mail_read" -> {
                val uid = args.need("uid")
                val m = withContext(Dispatchers.IO) { account.read(uid) }
                    ?: return ToolResult("ERROR: no message with uid $uid", null, null, null)
                ToolResult("From: ${m.from}\nDate: ${m.date}\nSubject: ${m.subject}\n\n${m.body}", null, null, null)
            }
            "naver_mail_send" -> {
                val to = args.need("to").split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
                val subject = args.str("subject").orEmpty()
                val body = args.need("body")
                if (to.isEmpty()) return ToolResult("ERROR: no recipient", null, null, null)
                if (!gate.confirm(RiskCategory.SEND, tr("Send this mail to ${to.joinToString(", ")}?", "${to.joinToString(", ")}에게 이 메일을 보낼까요?"))) {
                    return ToolResult("CANCELLED by user", null, null, null)
                }
                val answer = withContext(Dispatchers.IO) { account.send(to, subject, body) }
                ToolResult("Sent from ${account.address}. Server: ${answer.take(120)}", null, null, null)
            }
            else -> ToolResult("ERROR: unknown tool $name", null, null, null)
        }
    } catch (e: Exception) {
        ToolResult("ERROR: NAVER Mail: ${e.message ?: e.javaClass.simpleName}" + ConnectionHints.naver(e), null, null, null)
    }
}

/**
 * KakaoTalk help that needs no screen: what arrived lately (from the notification the app already keeps) and a quick
 * way into the app for a reply. A reply is written on the chat screen itself — KakaoTalk has no public intent that
 * sends a message — so the tools open the right place and leave the typing to the run.
 */
class KakaoTools(private val context: Context) : PhoneConnector {

    override val specs: List<ToolSpec> = listOf(
        spec(
            "kakao_messages",
            "KakaoTalk messages that arrived recently, from the phone's own notification access: who, what, and when " +
                "(newest first). Use it to see what needs an answer before opening the app.",
            "hours" to "How far back (default 24, at most 72).",
            "from" to "Only messages whose sender contains this name.",
        ),
        spec(
            "kakao_open",
            "Open KakaoTalk so the chat can be read and a reply typed. Use it after kakao_messages when the user asks " +
                "what was said or to answer someone; then work on the chat screen with the normal screen tools.",
            "chat" to "The sender or room to answer (a name from kakao_messages). Used to find it on screen.",
        ),
    )

    override val names: Set<String> = specs.mapTo(HashSet()) { it.name }

    override suspend fun call(name: String, args: JsonObject, gate: UserGate): ToolResult = try {
        when (name) {
            "kakao_messages" -> {
                val hours = (args.int("hours") ?: 24).coerceIn(1, 72)
                val only = args.str("from")?.trim()?.takeIf { it.isNotEmpty() }
                val rows = NotificationStore.get(context).recent(hours)
                    .filter { it.packageName == PACKAGE && it.removedAt == null }
                    .filter { only == null || it.title.contains(only, ignoreCase = true) }
                if (rows.isEmpty()) {
                    ToolResult(
                        "No KakaoTalk notifications in the last $hours hours. (Notification access may be off: Connectors › 알림.)",
                        null, null, null,
                    )
                } else {
                    val text = rows.takeLast(30).reversed().joinToString("\n") {
                        val at = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.KOREA).format(java.util.Date(it.postedAt))
                        "$at · ${it.title} · ${it.text}"
                    }
                    ToolResult(text, null, null, null)
                }
            }
            "kakao_open" -> {
                val intent = context.packageManager.getLaunchIntentForPackage(PACKAGE)
                    ?: return ToolResult("ERROR: KakaoTalk is not installed", null, null, null)
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                val chat = args.str("chat")?.trim().orEmpty()
                ToolResult(
                    if (chat.isNotEmpty()) {
                        "KakaoTalk is open. Find the chat with \"$chat\" (its search field, or the chat list) and type the reply there."
                    } else {
                        "KakaoTalk is open. Read the chat list or use its search field, then continue with the screen tools."
                    },
                    null, null, null,
                )
            }
            else -> ToolResult("ERROR: unknown tool $name", null, null, null)
        }
    } catch (e: Exception) {
        ToolResult("ERROR: KakaoTalk: ${e.message ?: e.javaClass.simpleName}", null, null, null)
    }

    private companion object {
        const val PACKAGE = "com.kakao.talk"

        fun spec(name: String, description: String, vararg props: Pair<String, String>) = ToolSpec(
            name,
            "[Phone connector] $description",
            buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    for ((k, d) in props) putJsonObject(k) {
                        put("type", "string")
                        put("description", d)
                    }
                }
                putJsonArray("required") { }
            },
        )
    }
}

private fun mailSpec(name: String, description: String, required: List<String> = emptyList(), vararg props: Pair<String, String>) = ToolSpec(
    name,
    "[NAVER Mail] $description",
    buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            for ((k, d) in props) putJsonObject(k) {
                put("type", "string")
                put("description", d)
            }
        }
        putJsonArray("required") { required.forEach { add(JsonPrimitive(it)) } }
    },
)

private fun spec(name: String, description: String, vararg props: Pair<String, String>) =
    mailSpec(name, description, emptyList(), *props)

private fun JsonObject.need(key: String): String =
    str(key)?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("$key required")
