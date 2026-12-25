package com.phoneuse.agent

import android.content.Context
import com.phoneuse.i18n.tr
import com.phoneuse.model.ToolSpec
import com.phoneuse.virtual.BackgroundDisplay
import com.phoneuse.virtual.ShellAccess
import kotlinx.serialization.json.JsonObject

/**
 * The background display's tools: a second screen the phone drives while the user keeps their own.
 *
 * Every action names its display explicitly (`input -d <id>`, `am start --display <id>`, `screencap -d <id>`), so
 * nothing here touches the phone in the user's hand — the app they are watching stays where it is.
 *
 * They need the shell user: Shizuku when it is running and this app is allowed, otherwise the app's own
 * wireless-debugging pairing; without either they refuse and say what to turn on. The screen in front is still
 * driven by the ordinary tap/scroll/get_screen tools.
 */
internal class BackgroundModule(private val context: Context) : ToolModule {
    override val specs: List<ToolSpec> = listOf(
        ToolSpec(
            "background_mode",
            "Turn the background display on or off. On, a second screen is created (through the shell user: Shizuku " +
                "when it is running and allowed, otherwise the app's own wireless-debugging connection) and apps " +
                "opened on it run without taking the phone from the user. Returns its display id and how it is run.",
            schema(
                required = listOf("on"),
                props = mapOf(
                    "on" to prop("boolean", "true creates the display, false takes it down."),
                    "width" to prop("integer", "Display width in pixels (default 1080)."),
                    "height" to prop("integer", "Display height in pixels (default 2400)."),
                    "dpi" to prop("integer", "Density in dpi (default 420)."),
                ),
            ),
        ),
        ToolSpec(
            "background_status",
            "Whether the background display is up, its id, and how commands reach the shell user (Shizuku, the app's " +
                "own wireless debugging pairing, or the app's own user).",
            schema(),
        ),
        ToolSpec(
            "background_open_app",
            "Start an app on the background display, from its launcher activity. The user's screen is not touched.",
            schema(
                required = listOf("package"),
                props = mapOf("package" to prop("string", "Package name, e.g. com.android.chrome.")),
            ),
        ),
        ToolSpec(
            "background_tap",
            "Tap a point on the background display (pixel coordinates of that display).",
            schema(
                required = listOf("x", "y"),
                props = mapOf("x" to prop("integer", "X pixel on the background display."), "y" to prop("integer", "Y pixel on the background display.")),
            ),
        ),
        ToolSpec(
            "background_long_press",
            "Press and hold a point on the background display.",
            schema(
                required = listOf("x", "y"),
                props = mapOf("x" to prop("integer", "X pixel."), "y" to prop("integer", "Y pixel.")),
            ),
        ),
        ToolSpec(
            "background_swipe",
            "Swipe on the background display (scrolling, sliders, drags).",
            schema(
                required = listOf("x1", "y1", "x2", "y2"),
                props = mapOf(
                    "x1" to prop("integer", "Start X."), "y1" to prop("integer", "Start Y."),
                    "x2" to prop("integer", "End X."), "y2" to prop("integer", "End Y."),
                    "duration_ms" to prop("integer", "Swipe length in milliseconds (default 300)."),
                ),
            ),
        ),
        ToolSpec(
            "background_text",
            "Type text into the focused field on the background display.",
            schema(required = listOf("text"), props = mapOf("text" to prop("string", "The text to type."))),
        ),
        ToolSpec(
            "background_key",
            "Press a system key on the background display: back, home, recents, enter, or a raw key code.",
            schema(
                required = listOf("key"),
                props = mapOf("key" to prop("string", "back, home, recents, enter, delete, or a number such as 4.")),
            ),
        ),
        ToolSpec(
            "background_screenshot",
            "A picture of the background display (PNG), for a screen whose element tree cannot be read from here.",
            schema(),
        ),
        ToolSpec(
            "background_displays",
            "What the phone reports about its displays, one line each (for checking which id to use).",
            schema(),
        ),
    )

    /** The phone's own screens, not text someone sent. */
    override val userText: Set<String> = setOf(
        "background_mode", "background_status", "background_open_app", "background_displays", "background_screenshot",
    )

    override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult = when (name) {
        "background_mode" -> setMode(args)
        "background_status" -> ToolResult(status(), null, null, null)
        "background_open_app" -> {
            val pkg = args.str("package") ?: throw ArgException("package required")
            BackgroundDisplay.openApp(pkg).fold(
                { component -> ToolResult(tr("OK: $pkg on display ${BackgroundDisplay.displayId} ($component)", "OK: ${BackgroundDisplay.displayId}번 화면에서 $pkg 실행 ($component)"), null, null, null) },
                { e -> ToolResult("ERROR: ${e.message}", null, null, null) },
            )
        }
        "background_tap" -> simple(BackgroundDisplay.tap(args.requireInt("x"), args.requireInt("y")))
        "background_long_press" -> simple(BackgroundDisplay.longPress(args.requireInt("x"), args.requireInt("y")))
        "background_swipe" -> simple(
            BackgroundDisplay.swipe(
                args.requireInt("x1"), args.requireInt("y1"), args.requireInt("x2"), args.requireInt("y2"),
                (args.int("duration_ms") ?: 300).toLong(),
            ),
        )
        "background_text" -> simple(BackgroundDisplay.text(args.str("text") ?: throw ArgException("text required")))
        "background_key" -> {
            val key = args.str("key") ?: throw ArgException("key required")
            val code = KEY_CODES[key.lowercase()] ?: key.toIntOrNull()
                ?: return ToolResult(tr("ERROR: unknown key $key", "ERROR: 알 수 없는 키 $key"), null, null, null)
            simple(BackgroundDisplay.key(code))
        }
        "background_screenshot" -> BackgroundDisplay.screenshot(this.context).fold(
            { bytes ->
                ToolResult(
                    tr("OK: the background display (${bytes.size} bytes).", "OK: 백그라운드 화면이에요 (${bytes.size} 바이트)."),
                    null, bytes, null,
                )
            },
            { e -> ToolResult("ERROR: ${e.message}", null, null, null) },
        )
        "background_displays" -> ToolResult(BackgroundDisplay.listDisplays(), null, null, null)
        else -> ToolResult(tr("ERROR: unknown tool ", "ERROR: 알 수 없는 도구 ") + name, null, null, null)
    }

    private suspend fun setMode(args: JsonObject): ToolResult {
        val on = args.bool("on") ?: throw ArgException("on required")
        if (!on) {
            return BackgroundDisplay.disable(this.context).fold(
                { ToolResult(tr("Background display is off.", "백그라운드 화면을 껐어요."), null, null, null) },
                { e -> ToolResult("ERROR: ${e.message}", null, null, null) },
            )
        }
        val width = args.int("width") ?: com.phoneuse.virtual.BackgroundDisplayPolicy.DEFAULT_WIDTH
        val height = args.int("height") ?: com.phoneuse.virtual.BackgroundDisplayPolicy.DEFAULT_HEIGHT
        val dpi = args.int("dpi") ?: com.phoneuse.virtual.BackgroundDisplayPolicy.DEFAULT_DPI
        return BackgroundDisplay.enable(this.context, width, height, dpi).fold(
            { id ->
                ToolResult(
                    tr(
                        "OK: background display $id is up (${width}x$height, ${dpi}dpi). Open an app on it with background_open_app; the user's screen is untouched.",
                        "OK: 백그라운드 화면 ${id}번이 준비됐어요 (${width}x$height, ${dpi}dpi). background_open_app으로 앱을 띄우세요. 사용자 화면은 그대로예요.",
                    ),
                    null, null, null,
                )
            },
            { e -> ToolResult("ERROR: ${e.message}", null, null, null) },
        )
    }

    private fun status(): String {
        val backend = ShellAccess.backend()
        val id = BackgroundDisplay.displayId
        val lines = mutableListOf<String>()
        val who = when (backend) {
            com.phoneuse.virtual.ShellBackend.SHIZUKU -> "Shizuku (running and allowed)"
            com.phoneuse.virtual.ShellBackend.ADB -> "the app's own adb (wireless debugging pairing)"
            com.phoneuse.virtual.ShellBackend.APP -> "the app's own user (background display needs Shizuku or a wireless debugging pairing)"
        }
        val whoKo = when (backend) {
            com.phoneuse.virtual.ShellBackend.SHIZUKU -> "시주쿠 (Shizuku 실행 중·권한 허용됨)"
            com.phoneuse.virtual.ShellBackend.ADB -> "앱 자체 ADB (무선 디버깅 페어링)"
            com.phoneuse.virtual.ShellBackend.APP -> "앱 자체 권한 (백그라운드 화면에는 시주쿠 또는 무선 디버깅 연결 필요)"
        }
        lines += tr("shell user: $who", "셸 권한: $whoKo")
        lines += if (id != null) {
            val how = when (BackgroundDisplay.route) {
                BackgroundDisplay.Route.VIRTUAL_DISPLAY -> tr("VirtualDisplay (live frames)", "VirtualDisplay (실시간 프레임)")
                BackgroundDisplay.Route.OVERLAY_DISPLAY -> tr("overlay display (shell screenshots)", "오버레이 디스플레이 (셸 스크린샷)")
                null -> ""
            }
            tr("background display: on, id $id · $how", "백그라운드 화면: 켜짐, ${id}번 · $how")
        } else {
            tr("background display: off", "백그라운드 화면: 꺼짐")
        }
        return lines.joinToString("\n")
    }

    private fun simple(result: Result<Unit>): ToolResult = result.fold(
        { ToolResult("OK", null, null, null) },
        { e -> ToolResult("ERROR: ${e.message}", null, null, null) },
    )

    private companion object {
        val KEY_CODES = mapOf(
            "back" to 4, "home" to 3, "recents" to 187, "enter" to 66, "delete" to 67, "tab" to 61,
            "power" to 26, "volume_up" to 24, "volume_down" to 25, "escape" to 111,
        )
    }
}
