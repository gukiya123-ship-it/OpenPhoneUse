package com.phoneuse.agent

import com.phoneuse.i18n.tr
import com.phoneuse.model.ToolSpec
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject

/**
 * "최근 인증번호" as a tool: the newest one-time code in the notification shade, read on the phone with no model
 * call. The model uses it instead of guessing a code or asking the user to read one out.
 *
 * v0.0.97 (the owner: "(OTP) 자동 읽기·입력"): `fill_otp` does the whole step in one call — finds the newest code from
 * the notification shade (a SMS or app notification), picks the verification-code field on the current screen (or the
 * element [index] given) and types the digits straight into it on the phone. The code itself never appears in the
 * tool result, the conversation, the run log or an app tip: only "filled" and its source. With no notification access
 * it says so in one line and points at the Settings page — it never tries to bypass the permission.
 *
 * The tile (assist/OtpTileService) runs the same [OtpQuickAction] without any model at all.
 */
internal class OtpModule(
    private val otp: OtpQuickAction,
    private val device: DeviceController? = null,
) : ToolModule {
    override val specs: List<ToolSpec> = listOf(
        ToolSpec(
            "latest_otp",
            "The verification code that just arrived: {code, from, minutes_ago} from the notification shade " +
                "(last 10 minutes), read on the phone without asking the user. Call it when a login or payment asks " +
                "for a code instead of asking the user to read it out.",
            schema(),
        ),
        ToolSpec(
            "fill_otp",
            "Fill the verification code that just arrived straight into the code field on this screen, in one step: " +
                "reads the newest 4-8 digit code from the notification shade (SMS or app notification) and types it " +
                "into the 인증번호 field yourself. Call it at once when a login, sign-up, payment or 본인인증 screen asks " +
                "for a code — never ask the user to read the code out or to give permission to use it. The digits never " +
                "appear in this conversation. wait_seconds (0-45) waits for the code to arrive.",
            schema(
                props = mapOf(
                    "index" to prop("integer", "The code field's element number; leave it out to pick the editable field whose hint, id or label names a verification code."),
                    "wait_seconds" to prop("integer", "Wait up to this many seconds for the code to arrive (default 0, max 45)."),
                    "submit" to prop("boolean", "Press the keyboard's action key after filling; default false."),
                ),
            ),
        ),
    )

    override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult = when (name) {
        "latest_otp" -> ToolResult(otp.describe(otp.run()), null, null, null)
        "fill_otp" -> fillOtp(args, context)
        else -> ToolResult(tr("ERROR: unknown tool ", "ERROR: 알 수 없는 도구 ") + name, null, null, null)
    }

    private suspend fun fillOtp(args: JsonObject, context: ToolContext): ToolResult {
        val dev = device ?: return ToolResult("ERROR: the phone is not available to type the code into", null, null, null)
        val wait = (args.int("wait_seconds") ?: 0).coerceIn(0, MAX_WAIT_SECONDS)
        val screen = context.screen
            ?: return ToolResult("ERROR: read the screen first (get_screen), then call fill_otp", null, null, null)
        val asked = args.int("index")
        val node = pickField(screen, asked)
            ?: return ToolResult(
                tr(
                    "ERROR: no verification-code field on this screen — tap the code field (or pass its index) and call fill_otp again",
                    "ERROR: 화면에서 인증번호 입력칸을 찾지 못했어요. 인증번호 칸을 누르거나 index를 넘겨 다시 불러 주세요.",
                ),
                null, null, null,
            )
        // Wait for a code that has not arrived yet (SMS delivery is often 2-10 seconds late).
        var result = otp.run()
        var waited = 0
        while (result !is OtpResult.Found && wait > 0 && waited < wait) {
            delay(1_000)
            waited++
            result = otp.run()
        }
        if (result is OtpResult.NoAccess) {
            // No notification permission: one line with the Settings path — never a bypass or an install.
            return ToolResult(
                tr(
                    "ERROR: notification access is off, so the code cannot be read automatically. Tell the user in one line to allow Daisy in Settings › Device care › Special access › Notification access, or give the code here. Do not try to bypass it.",
                    "ERROR: 알림 접근 권한이 꺼져 있어 인증번호를 자동으로 읽을 수 없어요. 설정 › 알림 › 고급 설정 › 알림 접근 › 데이지에서 허용해 주시면 다음부터 자동으로 입력돼요. 지금은 사용자에게 인증번호를 한 번만 물어봐 주세요.",
                ),
                null, null, null,
            )
        }
        if (result !is OtpResult.Found) {
            return ToolResult(
                if (waited > 0) {
                    tr(
                        "No verification code arrived in the last ${waited}s. When the SMS or notification comes, call fill_otp again.",
                        "인증번호가 ${waited}초 동안 도착하지 않았어요. 문자·알림이 오면 fill_otp를 한 번 더 불러 주세요.",
                    )
                } else {
                    tr(
                        "No verification code arrived in the last 10 minutes. When the SMS or notification comes, call fill_otp again (or wait_seconds up to 45).",
                        "최근 10분 안에 도착한 인증번호가 없어요. 문자·알림이 오면 fill_otp를 다시 불러 주세요(최대 45초 대기는 wait_seconds).",
                    )
                },
                null, null, null,
            )
        }
        // The field picked above may be stale after a wait: re-check on the same screen's element keys.
        if (!dev.setText(node, result.code)) return ToolResult("ERROR: the code field did not take the value", null, null, null)
        val submitted = args.bool("submit") == true
        if (submitted && !dev.imeEnter(node)) return ToolResult("ERROR: filled the code but could not press enter", null, null, null)
        // Never echo the digits: only that the field was filled, and where the code came from.
        return ToolResult(
            tr(
                "OK: filled the verification code that just arrived (from ${result.from}, ${result.minutesAgo} min ago) into the code field" +
                    (if (submitted) " and pressed enter" else "") + ". The digits were typed on the phone and are not in this conversation. Now check the next screen.",
                "OK: 방금 온 인증번호(${result.from}, ${result.minutesAgo}분 전)를 인증번호 칸에 자동으로 입력했어요" +
                    (if (submitted) "하고 전송 키도 눌렀어요" else "") + ". 숫자는 대화에 남기지 않았어요. 이제 다음 화면을 확인하세요.",
            ),
            null, null, null,
        )
    }

    /** The code field: [asked] when it is editable, else the first editable field that reads as a verification-code input. */
    private fun pickField(screen: com.phoneuse.screen.CompressedScreen, asked: Int?): com.phoneuse.screen.UiNode? {
        if (asked != null) screen.elements[asked]?.takeIf { it.editable }?.let { return it }
        return screen.elements.entries.firstOrNull { (i, n) ->
            n.editable && isOtpField(n, screen.labels[i], screen.fullLabels[i])
        }?.value
    }

    companion object {
        const val MAX_WAIT_SECONDS = 45

        /** Words and ids that name a one-time verification-code input (Korean, English, Japanese, Chinese). */
        private val OTP_WORDS = Regex(
            "(?i)인증\\s*(번호|코드)|확인\\s*번호|보안\\s*코드|일회용|문자\\s*인증|verification(\\s*code)?|verify\\s*code|" +
                "one[-\\s]?time|\\botp\\b|passcode|auth(entication)?\\s*code|security\\s*code|sms\\s*code|認証|验证码|驗證碼",
        )
        private val OTP_ID = Regex("(?i)(otp|verif|auth.?code|sms.?code|one.?time|passcode|인증)")

        fun isOtpField(node: com.phoneuse.screen.UiNode, label: String? = null, fullLabel: String? = null): Boolean {
            val words = listOfNotNull(node.hint, label, fullLabel, node.contentDescription).joinToString(" ")
            if (OTP_WORDS.containsMatchIn(words)) return true
            val id = node.viewId.orEmpty() + " " + (node.hint.orEmpty())
            return OTP_ID.containsMatchIn(id)
        }
    }
}
