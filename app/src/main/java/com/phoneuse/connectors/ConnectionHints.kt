package com.phoneuse.connectors

/**
 * What to say when a connector's request fails because its sign-in is gone, rather than because the network or the
 * request was wrong.
 *
 * A Google token expires or is revoked, an app password is changed: the tool then answers a bare 401 or a login line,
 * which reads like a fault in the app. The hint names the screen that fixes it (설정 › 연결), so the model can tell the
 * user in one line what to do instead of retrying the same call.
 */
object ConnectionHints {
    /** The words a Google refusal uses, in its error body or its status line. */
    private val AUTH = Regex("""(?i)(401|403|invalid_grant|invalid_token|unauthori[sz]ed|unauthenticated|token (has )?expired|insufficient (scope|permission))""")

    /** The words a mail server uses when the account or its app password is not accepted. */
    private val LOGIN = Regex("""(?i)(535|AUTHENTICATIONFAILED|invalid credentials|LOGIN failed|authentication failed|SMTP login)""")

    fun google(e: Exception): String {
        val text = e.message.orEmpty()
        if (!AUTH.containsMatchIn(text)) return ""
        return "\nThe Google connection needs signing in again: Settings › Connections › Google, then try once more."
    }

    fun naver(e: Exception): String {
        val text = e.message.orEmpty()
        if (!LOGIN.containsMatchIn(text)) return ""
        return "\nNAVER Mail is not accepting the account or its app password: check it in Settings › Connections › " +
            "NAVER Mail (an app password, not the account password), then try once more."
    }
}
