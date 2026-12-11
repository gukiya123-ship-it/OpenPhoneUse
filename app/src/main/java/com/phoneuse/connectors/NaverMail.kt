package com.phoneuse.connectors

import com.phoneuse.i18n.tr
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** The NAVER Mail account: the id (with or without @naver.com) and an application password. */
@kotlinx.serialization.Serializable
data class NaverConfig(val id: String = "", val appPassword: String = "") {
    val usable: Boolean get() = id.isNotBlank() && appPassword.isNotBlank()
    val address: String get() = id.trim().let { if (it.contains('@')) it else "$it@naver.com" }
    override fun toString() = "NaverConfig(id=$id, password=<redacted>)"
}

/**
 * NAVER Mail over its own IMAP and SMTP servers, with an app password (NAVER › 내정보 보호 › 2단계 인증 ›
 * 애플리케이션 비밀번호). The app password is the only credential kept, sealed by [ConnectorStore]; the account's
 * normal password is never asked for.
 *
 * Reading is IMAP (`imap.naver.com:993`, implicit TLS) and sending is SMTP (`smtp.naver.com:587`, STARTTLS). The
 * client is deliberately small: enough of RFC 3501 to list, read and search the inbox, and enough of RFC 5321 to send
 * one message. Text only — an HTML mail is returned as its readable text.
 */
class NaverMail(private val config: NaverConfig) {

    /** One message's headers and a usable part of its body. */
    data class Message(
        val uid: String,
        val from: String,
        val subject: String,
        val date: String,
        val body: String,
    )

    val address: String get() = config.address

    fun usable(): Boolean = config.usable

    /** The newest [count] messages of the inbox (or only unread ones), newest first. */
    fun recent(count: Int = 10, unreadOnly: Boolean = false): List<Message> = imap { session ->
        session.command("SELECT INBOX")
        val found = session.command(if (unreadOnly) "SEARCH UNSEEN" else "SEARCH ALL")
        val uids = Regex("\\b\\d{1,12}\\b").findAll(found.substringAfter("SEARCH", ""))
            .map { it.value }.toList().takeLast(count.coerceIn(1, 30)).reversed()
        uids.mapNotNull { uid -> session.fetch(uid, PREVIEW_BYTES) }
    }

    /** One message by uid, with its body up to [FULL_BYTES]. */
    fun read(uid: String): Message? = imap { session ->
        session.command("SELECT INBOX")
        session.fetch(uid, FULL_BYTES)
    }

    /** Sends a plain-text message; returns the server's last line (a 250 means the server took it). */
    fun send(to: List<String>, subject: String, body: String): String {
        if (!usable()) throw IllegalStateException(tr("NAVER Mail is not set up", "네이버 메일이 설정되지 않았어요"))
        val from = config.address
        val plain = Socket()
        plain.connect(InetSocketAddress(HOST_SMTP, 587), 15_000)
        plain.soTimeout = 20_000
        try {
            val reader = BufferedReader(InputStreamReader(plain.getInputStream(), Charsets.UTF_8))
            val writer = OutputStreamWriter(plain.getOutputStream(), Charsets.UTF_8)
            fun expect(prefix: String): String {
                val line = readSmtp(reader)
                if (!line.startsWith(prefix)) throw IllegalStateException("SMTP: $line")
                return line
            }
            fun send(line: String) {
                writer.write(line + "\r\n")
                writer.flush()
            }
            expect("220")
            send("EHLO phoneuse")
            readSmtp(reader)
            send("STARTTLS")
            expect("220")
            val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(plain, HOST_SMTP, 587, true) as SSLSocket
            tls.startHandshake()
            val inTls = BufferedReader(InputStreamReader(tls.inputStream, Charsets.UTF_8))
            val outTls = OutputStreamWriter(tls.outputStream, Charsets.UTF_8)
            fun sendTls(line: String) {
                outTls.write(line + "\r\n")
                outTls.flush()
            }
            fun expectTls(prefix: String): String {
                val line = readSmtp(inTls)
                if (!line.startsWith(prefix)) throw IllegalStateException("SMTP: $line")
                return line
            }
            sendTls("EHLO phoneuse")
            readSmtp(inTls)
            sendTls("AUTH LOGIN")
            expectTls("334")
            sendTls(base64(config.id.trim().substringBefore('@')))
            expectTls("334")
            sendTls(base64(config.appPassword.trim().replace(" ", "")))
            val auth = readSmtp(inTls)
            if (!auth.startsWith("235")) throw IllegalStateException("SMTP login: $auth")
            sendTls("MAIL FROM:<$from>")
            expectTls("250")
            for (address in to.map { it.trim() }.filter { it.isNotEmpty() }) {
                sendTls("RCPT TO:<$address>")
                expectTls("25")
            }
            sendTls("DATA")
            expectTls("354")
            outTls.write(
                buildString {
                    append("From: ").append(from).append("\r\n")
                    append("To: ").append(to.joinToString(", ")).append("\r\n")
                    append("Subject: ").append(encodeHeader(subject)).append("\r\n")
                    append("Date: ").append(SimpleDateFormat("EEE, d MMM yyyy HH:mm:ss Z", Locale.US).format(Date())).append("\r\n")
                    append("MIME-Version: 1.0\r\n")
                    append("Content-Type: text/plain; charset=UTF-8\r\n")
                    append("Content-Transfer-Encoding: base64\r\n\r\n")
                    append(base64Lines(body))
                    append("\r\n.\r\n")
                },
            )
            outTls.flush()
            return readSmtp(inTls).trim()
        } finally {
            runCatching { plain.close() }
        }
    }

    private fun base64(text: String): String = Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))

    private fun base64Lines(text: String): String =
        Base64.getMimeEncoder(76, "\r\n".toByteArray()).encodeToString(text.toByteArray(Charsets.UTF_8))

    /** A subject that is not plain ASCII goes out as an RFC 2047 encoded word; a plain one goes as it is. */
    private fun encodeHeader(text: String): String =
        if (text.all { it.code in 32..126 }) text else "=?UTF-8?B?" + base64(text) + "?="

    /** Run [block] against one IMAP connection; the connection is always logged out and closed. */
    private fun <T> imap(block: (Session) -> T): T {
        if (!usable()) throw IllegalStateException(tr("NAVER Mail is not set up", "네이버 메일이 설정되지 않았어요"))
        val socket = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket() as SSLSocket
        socket.connect(InetSocketAddress(HOST_IMAP, 993), 15_000)
        socket.soTimeout = 20_000
        try {
            val reader = BufferedReader(InputStreamReader(socket.inputStream, Charsets.ISO_8859_1))
            val writer = OutputStreamWriter(socket.outputStream, Charsets.ISO_8859_1)
            val session = Session(reader, writer, config.id.trim().substringBefore('@'), config.appPassword.trim().replace(" ", ""))
            session.readResponse() // greeting
            return try {
                session.login()
                block(session)
            } finally {
                runCatching { session.command("LOGOUT") }
            }
        } finally {
            runCatching { socket.close() }
        }
    }

    private class Session(
        val reader: BufferedReader,
        val writer: OutputStreamWriter,
        private val user: String,
        private val password: String,
    ) {
        private var counter = 0

        /** One complete response for [line], literals included; a NO or BAD answer throws. */
        fun command(line: String): String {
            val tag = "A" + (++counter)
            writer.write("$tag $line\r\n")
            writer.flush()
            val text = readResponse(tag)
            if (text.contains("\n$tag NO ") || text.contains("\n$tag BAD ")) {
                throw IllegalStateException(text.lineSequence().lastOrNull { it.isNotBlank() }.orEmpty().take(200))
            }
            return text
        }

        fun login() = command("LOGIN ${quote(user)} ${quote(password)}")

        fun fetch(uid: String, limit: Int): Message? {
            val raw = command("FETCH $uid (UID BODY.PEEK[]<0.$limit>)")
            return parse(raw, uid)
        }

        /** Reads until the line starting with [tag] (or, with none, an untagged reply), keeping literal contents. */
        fun readResponse(tag: String? = null): String {
            val sb = StringBuilder()
            while (true) {
                val line = reader.readLine() ?: return sb.toString()
                val literal = Regex("\\{(\\d+)}$").find(line.trimEnd())
                sb.append(line).append('\n')
                if (literal != null) {
                    val count = literal.groupValues[1].toIntOrNull() ?: 0
                    if (count > 0) {
                        val buffer = CharArray(count)
                        var read = 0
                        while (read < count) {
                            val n = reader.read(buffer, read, count - read)
                            if (n < 0) break
                            read += n
                        }
                        sb.append(buffer, 0, read).append('\n')
                    }
                    continue
                }
                if (tag != null && line.startsWith(tag)) return sb.toString()
                if (tag == null && (line.startsWith("*") || line.startsWith("+"))) return sb.toString()
                if (tag != null) continue
            }
        }

        private fun parse(raw: String, uid: String): Message? {
            // "A4 OK ... FETCH (UID 12 BODY[]<0> {1234}" then the literal, then ")" and the tagged OK.
            val bodyAt = raw.indexOf("BODY[]")
            val content = if (bodyAt >= 0) {
                val afterLiteralHeader = raw.indexOf('\n', bodyAt)
                val end = raw.lastIndexOf("\nA")
                if (afterLiteralHeader >= 0 && end > afterLiteralHeader) raw.substring(afterLiteralHeader + 1, end) else ""
            } else {
                ""
            }
            if (content.isBlank()) return null
            val normalized = content.replace("\r\n", "\n")
            val headEnd = normalized.indexOf("\n\n")
            val headers = (if (headEnd >= 0) normalized.substring(0, headEnd) else normalized).replace("\n ", " ").replace("\n\t", " ")
            val body = if (headEnd >= 0) normalized.substring(headEnd + 2).trim() else ""
            fun header(name: String): String = headers.lineSequence()
                .firstOrNull { it.startsWith("$name:", ignoreCase = true) }
                ?.substringAfter(':')?.trim().orEmpty()
            return Message(
                uid = uid,
                from = decodeHeader(header("From")),
                subject = decodeHeader(header("Subject")),
                date = header("Date"),
                body = readable(body),
            )
        }

        private fun quote(text: String): String = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }

    private companion object {
        const val HOST_IMAP = "imap.naver.com"
        const val HOST_SMTP = "smtp.naver.com"
        const val PREVIEW_BYTES = 4000
        const val FULL_BYTES = 60000

        /** One SMTP reply: every line up to the one whose 4th character is a space (a multi-line reply). */
        fun readSmtp(reader: BufferedReader): String {
            val sb = StringBuilder()
            while (true) {
                val line = reader.readLine() ?: return sb.toString()
                sb.append(line).append('\n')
                if (line.length < 4 || line[3] == ' ') return sb.toString()
            }
        }

        fun decodeHeader(value: String): String {
            if (!value.contains("=?UTF-8?")) return value.trim()
            val pattern = Regex("=\\?UTF-8\\?([BbQq])\\?([^?]*)\\?=")
            return pattern.replace(value) { m ->
                val data = m.groupValues[2]
                val bytes = if (m.groupValues[1].equals("B", ignoreCase = true)) {
                    runCatching { Base64.getMimeDecoder().decode(data) }.getOrNull()
                } else {
                    runCatching { java.net.URLDecoder.decode(data.replace('_', ' '), "UTF-8") }.getOrNull()?.toByteArray(Charsets.UTF_8)
                }
                bytes?.toString(Charsets.UTF_8) ?: m.value
            }.trim()
        }

        /** A mail body as readable text: HTML turned into lines, quoted-printable soft breaks joined, blanks cut. */
        fun readable(body: String): String {
            var text = body.replace(Regex("=\\r?\\n"), "")
            if (text.contains("<html", ignoreCase = true) || text.contains("<div", ignoreCase = true)) {
                text = text
                    .replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ")
                    .replace(Regex("(?i)<br\\s*/?>"), "\n")
                    .replace(Regex("(?i)</(p|div|li|tr|h[1-6])>"), "\n")
                    .replace(Regex("(?i)<li[^>]*>"), "\n- ")
                    .replace(Regex("<[^>]+>"), " ")
                    .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                    .replace("&quot;", "\"")
            }
            return text.lineSequence()
                .map { it.replace(Regex("[ \\t\\u00A0]+"), " ").trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
                .trim()
        }
    }
}
