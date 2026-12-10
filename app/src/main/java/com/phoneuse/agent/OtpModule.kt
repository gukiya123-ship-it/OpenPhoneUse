package com.phoneuse.agent

import com.phoneuse.i18n.tr
import com.phoneuse.model.ToolSpec
import kotlinx.serialization.json.JsonObject

/**
 * "최근 인증번호" as a tool: the newest one-time code in the notification shade, read on the phone with no model
 * call. The model uses it instead of guessing a code or asking the user to read one out.
 *
 * The tile (assist/OtpTileService) runs the same [OtpQuickAction] without any model at all.
 */
internal class OtpModule(private val otp: OtpQuickAction) : ToolModule {
    override val specs: List<ToolSpec> = listOf(
        ToolSpec(
            "latest_otp",
            "The verification code that just arrived: {code, from, minutes_ago} from the notification shade " +
                "(last 10 minutes), read on the phone without asking the user. Call it when a login or payment asks " +
                "for a code instead of asking the user to read it out.",
            schema(),
        ),
    )

    override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult = when (name) {
        "latest_otp" -> ToolResult(otp.describe(otp.run()), null, null, null)
        else -> ToolResult(tr("ERROR: unknown tool ", "ERROR: 알 수 없는 도구 ") + name, null, null, null)
    }
}
