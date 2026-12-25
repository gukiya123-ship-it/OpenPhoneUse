package com.phoneuse.agent

import com.phoneuse.i18n.tr
import com.phoneuse.model.ToolSpec
import com.phoneuse.pc.PcAction
import com.phoneuse.pc.PcRemote
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The user's PC, driven directly: its screen as a picture, and that machine's own mouse, keyboard, windows, files,
 * browser and shell through the remote agent (see [com.phoneuse.pc.PcRemote], `pc-agent.py`).
 *
 * These are the fast path. One call is one action with the PC's new screen in the same answer, so the model looks at
 * the PC it is clicking rather than describing the task and waiting for another AI on that machine. A long or
 * multi-app job still goes to `pc_aside` (see [PcAsideModule]), which drives the PC's own desktop AI.
 *
 * Coordinates: the PC agent takes fractions of the screen (0..1). A model reading a 1280-pixel-wide picture tends to
 * answer in pixels, so a number above 1 is read as a pixel of the picture it last saw (or of the monitor when it has
 * seen none), rather than being clamped to the edge and landing somewhere it never chose.
 *
 * Nothing here touches the phone's screen: a PC click while the user is in another app leaves that app alone.
 */
internal class PcControlModule(private val pc: PcRemote) : ToolModule {
    /** The pixels of the last PC picture this run saw: the frame a pixel coordinate is counted in. */
    private var shotWidth = 0
    private var shotHeight = 0

    /** The monitor's own pixels, read from the PC once, for a pixel coordinate given before any picture. */
    private var monitorWidth = 0
    private var monitorHeight = 0

    override val specs: List<ToolSpec> = listOf(
        ToolSpec(
            NAME_SCREEN,
            "See the user's PC screen: the picture of that monitor, taken now. Use it before a PC click (the picture " +
                "says where things are), after a step that should have changed the screen, and whenever the request is " +
                "about what is on the PC. This is the PC, not this phone, and nothing here touches the phone's screen. " +
                "The picture is attached to the result; its size is in the text.",
            schema(
                props = mapOf(
                    "mode" to enumProp("Picture size and quality. turbo (default) is fastest, sharp is clearest for small text.", MODES),
                    "since" to prop("string", "The hash of the picture you already have: when the screen has not changed, no picture is sent again."),
                ),
            ),
        ),
        ToolSpec(
            NAME_CLICK,
            "Click on the user's PC at a point of its screen. Read pc_screen first, then give the point as a fraction of " +
                "that picture: x 0..1 from the left edge, y 0..1 from the top (the centre is 0.5, 0.5). A number above 1 " +
                "is taken as a pixel of the picture. The answer carries the PC's new screen, so one click and one look " +
                "are one call.",
            schema(
                required = listOf("x", "y"),
                props = mapOf(
                    "x" to prop("number", "0..1 across the screen (or a pixel of the picture when above 1)."),
                    "y" to prop("number", "0..1 down the screen (or a pixel of the picture when above 1)."),
                    "button" to enumProp("left (default), right, or double for a double click.", BUTTONS),
                    "shot" to prop("boolean", "Take a new picture with the answer (default true; false only when the next step does not depend on the screen)."),
                ),
            ),
        ),
        ToolSpec(
            NAME_SCROLL,
            "Scroll on the user's PC with the mouse wheel: positive moves up, negative down. Give x and y to put the " +
                "pointer over the list first (otherwise it scrolls where the pointer already is). The answer carries the " +
                "PC's new screen.",
            schema(
                required = listOf("dy"),
                props = mapOf(
                    "dy" to prop("integer", "Notches: 3 up, -3 down, -10 for a long page."),
                    "x" to prop("number", "0..1 across the screen, over the list to scroll (with y)."),
                    "y" to prop("number", "0..1 down the screen, over the list to scroll (with x)."),
                    "shot" to prop("boolean", "Take a new picture with the answer (default true)."),
                ),
            ),
        ),
        ToolSpec(
            NAME_DRAG,
            "Drag with the left button held on the user's PC, from one point of the screen to another: moving a window, " +
                "a slider, a file, a selection. Both points are fractions like pc_click's.",
            schema(
                required = listOf("from_x", "from_y", "to_x", "to_y"),
                props = mapOf(
                    "from_x" to prop("number", "0..1 where the drag starts."),
                    "from_y" to prop("number", "0..1 where the drag starts."),
                    "to_x" to prop("number", "0..1 where the drag ends."),
                    "to_y" to prop("number", "0..1 where the drag ends."),
                    "shot" to prop("boolean", "Take a new picture with the answer (default true)."),
                ),
            ),
        ),
        ToolSpec(
            NAME_TYPE,
            "Type text on the user's PC into whatever field has the focus (click it first with pc_click). Korean and " +
                "other non-ASCII text is pasted in, so it arrives whole. Enter after the text when the field should be " +
                "submitted.",
            schema(
                required = listOf("text"),
                props = mapOf(
                    "text" to prop("string", "What to type, up to 4000 characters."),
                    "enter" to prop("boolean", "Press Enter after the text (default false)."),
                    "shot" to prop("boolean", "Take a new picture with the answer (default true)."),
                ),
            ),
        ),
        ToolSpec(
            NAME_HOTKEY,
            "Press keys on the user's PC: one key (enter, esc, tab, f5, delete, print screen is not available) or " +
                "several together (ctrl+s, alt+tab, ctrl+shift+esc, win+d). Letters and digits only, at most 12 " +
                "characters each; win is the Windows key.",
            schema(
                required = listOf("keys"),
                props = mapOf(
                    "keys" to buildJsonArrayProp("The keys, in order: [\"ctrl\", \"s\"], or [\"enter\"]."),
                    "shot" to prop("boolean", "Take a new picture with the answer (default true)."),
                ),
            ),
        ),
        ToolSpec(
            NAME_WINDOWS,
            "List the windows open on the user's PC, the active one first, with the id pc_window_action needs. Use it " +
                "to switch to an app, find a window to close, or see what is running before acting.",
            schema(
                props = mapOf(
                    "limit" to prop("integer", "How many windows (default 80, at most 150)."),
                ),
            ),
        ),
        ToolSpec(
            NAME_WINDOW_ACTION,
            "Act on one window of the user's PC by its id from pc_windows: focus (bring it to the front), minimize, " +
                "maximize, restore or close. Closing a window with unsaved work loses it, so save first (ctrl+s).",
            schema(
                required = listOf("id", "action"),
                props = mapOf(
                    "id" to prop("integer", "The window id pc_windows listed."),
                    "action" to enumProp("What to do with the window.", WINDOW_ACTIONS),
                    "shot" to prop("boolean", "Take a new picture with the answer (default true)."),
                ),
            ),
        ),
        ToolSpec(
            NAME_OPEN_URL,
            "Open a page on the user's PC in its default browser: an address, or words to search. Use it for what is " +
                "better on the bigger screen (a long read, a site that needs a PC) instead of opening it on this phone.",
            schema(
                required = listOf("url"),
                props = mapOf(
                    "url" to prop("string", "An http(s) address, a bare domain, or words to search."),
                    "engine" to enumProp("Search engine when the value is not an address (default naver).", ENGINES),
                ),
            ),
        ),
        ToolSpec(
            NAME_SHELL,
            "Run one command on the user's PC (cmd or PowerShell) and read what it printed. For things a command does " +
                "better than a click: a file listing, a rename, a program, a setting. It ends within 8 seconds; a longer " +
                "job starts its own window instead.",
            schema(
                required = listOf("cmd"),
                props = mapOf(
                    "cmd" to prop("string", "The command line, up to 4000 characters."),
                    "shell" to enumProp("cmd (default) or powershell.", SHELLS),
                    "timeout" to prop("integer", "Seconds to wait, 1..8 (default 8)."),
                ),
            ),
        ),
        ToolSpec(
            NAME_CLIPBOARD,
            "Read or write the user's PC clipboard. action=read returns the text on it (something the user copied " +
                "there); action=write puts text on it, and paste also presses Ctrl+V into the field that has the focus.",
            schema(
                required = listOf("action"),
                props = mapOf(
                    "action" to enumProp("read the clipboard, or write to it.", CLIPBOARD_ACTIONS),
                    "text" to prop("string", "What to put on the clipboard (action=write)."),
                    "paste" to prop("boolean", "After writing, paste it with Ctrl+V (default false)."),
                ),
            ),
        ),
        ToolSpec(
            NAME_FILES_SEARCH,
            "Find files and folders on the user's PC by name, under one of the known folders. Use it before opening " +
                "anything, so the path is the real one: it says each match's folder, size and modified time.",
            schema(
                required = listOf("query"),
                props = mapOf(
                    "query" to prop("string", "Words that all appear in the name (e.g. \"보고서 12월\")."),
                    "root" to enumProp("Which folder to search under (default desktop).", ROOTS),
                    "path" to prop("string", "A folder below the root to start from, e.g. \"2026\"."),
                    "max" to prop("integer", "How many matches (default 40, at most 200)."),
                    "depth" to prop("integer", "How deep to walk (default 4, at most 8)."),
                ),
            ),
        ),
        ToolSpec(
            NAME_FILES_OPEN,
            "Open a file or folder on the user's PC with the program that belongs to it (the PDF in the PDF viewer, the " +
                "folder in Explorer). The path is the one pc_files_search printed.",
            schema(
                required = listOf("path"),
                props = mapOf(
                    "root" to enumProp("The folder the path is counted from (default downloads).", ROOTS),
                    "path" to prop("string", "The path below the root, e.g. \"보고서.docx\" or \"2026/12\"."),
                ),
            ),
        ),
        // v0.0.84: the pc-remote 3.7.0 direct input bridge (mouse, key combo, app launch) and health.
        ToolSpec(
            NAME_HEALTH,
            "Is the user's PC reachable right now: its name, the remote agent's version, whether Aside is installed and " +
                "the monitor size. Use it before PC work when the PC may be asleep, and to tell the user briefly that " +
                "the PC is offline instead of trying more PC calls.",
            schema(),
        ),
        ToolSpec(
            NAME_SHOT,
            "Take a picture of the user's PC screen right now (the same picture as pc_screen). The picture is attached " +
                "to the result, and the tablet task screen shows it as the PC screen.",
            schema(
                props = mapOf(
                    "mode" to enumProp("Picture size and quality. turbo (default) is fastest, sharp is clearest for small text.", MODES),
                    "since" to prop("string", "The hash of the picture you already have: when the screen has not changed, no picture is sent again."),
                ),
            ),
        ),
        ToolSpec(
            NAME_MOUSE,
            "Direct mouse input on the user's PC: click (default), double_click, right_click, move, scroll or drag. " +
                "Give x and y as 0..1 fractions of the screen (coord_mode norm, default: converted to 0..1000) or as " +
                "monitor pixels (coord_mode screen). scroll takes delta (notches, negative = up); drag takes to_x and to_y.",
            schema(
                props = mapOf(
                    "action" to enumProp("What the mouse does (default click).", MOUSE_ACTIONS),
                    "x" to prop("number", "0..1 across the screen (or pixels with coord_mode screen)."),
                    "y" to prop("number", "0..1 down the screen (or pixels with coord_mode screen)."),
                    "coord_mode" to enumProp("norm (0..1000, default; 0..1 fractions are scaled) or screen (pixels).", COORD_MODES),
                    "delta" to prop("integer", "Scroll notches (positive down/right, negative up/left)."),
                    "to_x" to prop("number", "Drag end x."),
                    "to_y" to prop("number", "Drag end y."),
                ),
            ),
        ),
        ToolSpec(
            NAME_KEY,
            "Press a key or key combination on the user's PC: enter, esc, tab, space, f5, delete, ctrl+f, ctrl+c, " +
                "ctrl+v, alt+tab, alt+f4, win+r, win+d … (joined with +). count presses it repeatedly.",
            schema(
                required = listOf("keys"),
                props = mapOf(
                    "keys" to prop("string", "The combo, e.g. ctrl+f or enter."),
                    "count" to prop("integer", "How many times (default 1, at most 50)."),
                ),
            ),
        ),
        ToolSpec(
            NAME_LAUNCH,
            "Start an app on the user's PC by its Start-menu name (e.g. Chrome, 메모장, 카카오톡) or by its app id. " +
                "Then take a picture with pc_screenshot.",
            schema(
                props = mapOf(
                    "name" to prop("string", "The app's name as it appears in the Start menu."),
                    "app_id" to prop("string", "The app's id from the Start menu, when known."),
                ),
            ),
        ),
    )

    override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult = when (name) {
        NAME_SCREEN -> screen(args)
        NAME_SHOT -> screen(args)
        NAME_HEALTH -> health()
        NAME_MOUSE -> mouse(args)
        NAME_KEY -> key(args)
        NAME_LAUNCH -> launch(args)
        NAME_CLICK -> click(args)
        NAME_SCROLL -> scroll(args)
        NAME_DRAG -> drag(args)
        NAME_TYPE -> type(args)
        NAME_HOTKEY -> hotkey(args)
        NAME_WINDOWS -> windows(args)
        NAME_WINDOW_ACTION -> windowAction(args)
        NAME_OPEN_URL -> openUrl(args)
        NAME_SHELL -> shell(args)
        NAME_CLIPBOARD -> clipboard(args)
        NAME_FILES_SEARCH -> searchFiles(args)
        NAME_FILES_OPEN -> openFile(args)
        else -> ToolResult("ERROR: unknown tool $name", null, null, null)
    }

    // ---------------------------------------------------------------- the screen

    /** v0.0.84: the PC screen as a picture in the task workspace too (tablet split pane / phone mini window). */
    private fun publish(frame: ByteArray?, width: Int, height: Int) {
        if (frame == null || width <= 0 || height <= 0) return
        runCatching { com.phoneuse.service.WorkFrameStore.publishPc(frame, width, height) }
    }

    private suspend fun health(): ToolResult {
        val h = pc.health().getOrElse { return unreachable(it) }
        tellPcOfflineIfAny(h)
        val text = buildString {
            append("OK: PC ").append(h.host.ifBlank { "?" })
            if (h.agentVersion.isNotBlank()) append(" · agent ").append(h.agentVersion)
            append(if (h.asideAvailable) " · Aside ready" else " · Aside not installed")
            if (h.screenWidth > 0) append(" · screen ${h.screenWidth}×${h.screenHeight}")
        }
        return ToolResult(text, null, null, null)
    }

    private fun tellPcOfflineIfAny(h: com.phoneuse.pc.PcHealth) {
        // A live health answer: clear the offline note of this run.
        pcOffline = false
    }

    private var pcOffline = false

    private suspend fun mouse(args: JsonObject): ToolResult {
        val action = (args.str("action") ?: "click").trim().lowercase()
        if (action !in MOUSE_ACTIONS) throw ArgException("action must be one of ${MOUSE_ACTIONS.joinToString(", ")}")
        val mode = (args.str("coord_mode") ?: "norm").trim().lowercase()
        if (mode !in COORD_MODES) throw ArgException("coord_mode must be norm or screen")
        fun coord(v: Double?): Double? = v?.let { if (mode == "norm" && it in -1.0..1.0) it * 1000.0 else it }
        val x = coord(args.num("x"))
        val y = coord(args.num("y"))
        if (action != "scroll" && (x == null || y == null)) throw ArgException("x and y are required for $action")
        if (action == "drag") {
            val tx = args.num("to_x") ?: throw ArgException("to_x required for drag")
            val ty = args.num("to_y") ?: throw ArgException("to_y required for drag")
            val said = pc.mouse(action, x, y, mode, null, coord(tx), coord(ty)).getOrElse { return unreachable(it) }
            return ToolResult("OK: dragged on the PC ($said)", null, null, null)
        }
        val said = pc.mouse(action, x, y, mode, args.int("delta"), null, null).getOrElse { return unreachable(it) }
        return ToolResult("OK: mouse $action on the PC", null, null, null)
    }

    private suspend fun key(args: JsonObject): ToolResult {
        val keys = args.str("keys")?.trim().orEmpty()
        if (keys.isEmpty()) throw ArgException("keys required")
        val count = (args.int("count") ?: 1).coerceIn(1, 50)
        pc.inputKey(keys, count).getOrElse { return unreachable(it) }
        return ToolResult("OK: pressed $keys on the PC", null, null, null)
    }

    private suspend fun launch(args: JsonObject): ToolResult {
        val name = args.str("name")?.trim().orEmpty()
        val appId = args.str("app_id")?.trim().orEmpty()
        if (name.isEmpty() && appId.isEmpty()) throw ArgException("name or app_id required")
        val said = pc.launchApp(name, appId).getOrElse { return unreachable(it) }
        val matched = Regex("\"name\"\\s*:\\s*\"([^\"]+)\"").find(said)?.groupValues?.get(1) ?: name
        return ToolResult("OK: launched $matched on the PC", null, null, null)
    }

    private suspend fun screen(args: JsonObject): ToolResult {
        val mode = mode(args.str("mode"))
        val since = args.str("since")?.trim().orEmpty()
        val shot = pc.screenshot(mode, since).getOrElse { return unreachable(it) }
        remember(shot.width, shot.height)
        // v0.0.84: the PC picture also lands in the task viewer (tablet split pane / phone mini window).
        publish(shot.jpeg, shot.width, shot.height)
        val text = StringBuilder()
        if (shot.jpeg == null) {
            text.append("OK: the PC screen has not changed since $since (${shot.mode}, ${shot.width}×${shot.height}).")
            text.append("\nNo picture is sent again: work from the one you already have.")
        } else {
            text.append("OK: PC screen ${shot.width}×${shot.height} (${shot.mode}, ${kb(shot.bytes)}, ${shot.ms} ms), picture attached.")
            text.append("\nThis is the PC's own monitor, not this phone. ")
            text.append(coordinateHelp(shot.width, shot.height))
        }
        text.append("\nHash ").append(shot.hash)
        return ToolResult(text.toString(), null, shot.jpeg, null)
    }

    // ---------------------------------------------------------------- pointer and keyboard

    private suspend fun click(args: JsonObject): ToolResult {
        val x = args.num("x") ?: throw ArgException("x required")
        val y = args.num("y") ?: throw ArgException("y required")
        val button = when (val b = args.str("button")?.trim()?.lowercase()) {
            null, "" -> "left"
            "left", "right", "double" -> b
            else -> throw ArgException("button must be left, right or double, not '$b'")
        }
        val (fx, fy) = fraction(x, y)
        val action = pc.click(fx, fy, button, args.bool("shot") ?: true).getOrElse { return unreachable(it) }
        val what = if (button == "double") "double-clicked" else "clicked $button"
        return act("$what at ${pt(fx, fy)}", action)
    }

    private suspend fun scroll(args: JsonObject): ToolResult {
        val dy = args.int("dy") ?: throw ArgException("dy required")
        if (dy == 0) throw ArgException("dy must not be 0")
        if (dy > 60 || dy < -60) throw ArgException("dy is too far (60 notches at most)")
        val x = args.num("x")
        val y = args.num("y")
        val point = if (x != null && y != null) fraction(x, y) else null
        val action = pc.scroll(dy, point?.first, point?.second, args.bool("shot") ?: true).getOrElse { return unreachable(it) }
        val where = point?.let { " over ${pt(it.first, it.second)}" }.orEmpty()
        // The answer already says which way and how far, so the agent's own notches line would only repeat it.
        return act("scrolled ${if (dy > 0) "up" else "down"} ${kotlin.math.abs(dy)} notches$where", action, mentionDetail = false)
    }

    private suspend fun drag(args: JsonObject): ToolResult {
        val fromX = args.num("from_x") ?: throw ArgException("from_x required")
        val fromY = args.num("from_y") ?: throw ArgException("from_y required")
        val toX = args.num("to_x") ?: throw ArgException("to_x required")
        val toY = args.num("to_y") ?: throw ArgException("to_y required")
        val (fx1, fy1) = fraction(fromX, fromY)
        val (fx2, fy2) = fraction(toX, toY)
        val action = pc.drag(fx1, fy1, fx2, fy2, args.bool("shot") ?: true).getOrElse { return unreachable(it) }
        return act("dragged ${pt(fx1, fy1)} → ${pt(fx2, fy2)}", action)
    }

    private suspend fun type(args: JsonObject): ToolResult {
        val text = args.str("text").orEmpty()
        if (text.isEmpty()) throw ArgException("text required")
        if (text.length > 4000) throw ArgException("text is too long (4000 characters at most)")
        val action = pc.inputType(text, args.bool("enter") ?: false, args.bool("shot") ?: true)
            .getOrElse { return unreachable(it) }
        val enters = if (args.bool("enter") == true) " and pressed Enter" else ""
        return act("typed ${text.length} characters$enters", action, mentionDetail = false)
    }

    private suspend fun hotkey(args: JsonObject): ToolResult {
        val keys = args.strings("keys").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (keys.isEmpty()) throw ArgException("keys required")
        for (key in keys) {
            if (!KEY.matches(key)) throw ArgException("'$key' is not a key name (letters and digits, e.g. ctrl, s, f5, esc)")
        }
        val action = pc.hotkey(keys, args.bool("shot") ?: true).getOrElse { return unreachable(it) }
        return act("pressed ${keys.joinToString("+")}", action)
    }

    // ---------------------------------------------------------------- windows

    private suspend fun windows(args: JsonObject): ToolResult {
        val listed = pc.windows((args.int("limit") ?: 80).coerceIn(1, 150)).getOrElse { return unreachable(it) }
        if (listed.windows.isEmpty()) {
            return ToolResult("OK: no window lists on the PC right now (the agent may be running headless).", null, null, null)
        }
        val text = StringBuilder("OK: ${listed.count} window${if (listed.count == 1) "" else "s"} open on the PC")
        if (listed.truncated) text.append(" (showing ${listed.windows.size})")
        text.append(". The active one is marked *; the id is what pc_window_action takes.")
        for (w in listed.windows) {
            text.append("\n- ").append(w.id)
            if (w.foreground) text.append(" *")
            text.append(" · ").append(w.process.ifBlank { "?" })
            text.append(" · ").append(w.title.ifBlank { "(no title)" })
            if (w.minimized) text.append(" (minimized)")
        }
        return ToolResult(text.toString(), null, null, null)
    }

    private suspend fun windowAction(args: JsonObject): ToolResult {
        val id = args.int("id")?.toLong() ?: throw ArgException("id required (from pc_windows)")
        val action = args.str("action")?.trim()?.lowercase().orEmpty()
        if (action !in WINDOW_ACTIONS) throw ArgException("action must be one of ${WINDOW_ACTIONS.joinToString(", ")}")
        val done = pc.windowAction(id, action, args.bool("shot") ?: true).getOrElse { return unreachable(it) }
        val title = done.detail.substringAfter(" · ", "").ifBlank { "window $id" }
        return act("$action on '$title'", done, mentionDetail = false)
    }

    // ---------------------------------------------------------------- browser, shell, clipboard

    private suspend fun openUrl(args: JsonObject): ToolResult {
        val url = args.str("url")?.trim().orEmpty()
        if (url.isEmpty()) throw ArgException("url required")
        if (url.length > 2000) throw ArgException("url is too long (2000 characters at most)")
        val engine = args.str("engine")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: "naver"
        if (engine !in ENGINES) throw ArgException("engine must be naver or google")
        val action = pc.openUrl(url, engine).getOrElse { return unreachable(it) }
        val opened = action.detail.ifBlank { url }
        return ToolResult(
            "OK: opened on the PC's browser — $opened" + pictureLine(action),
            null, action.jpeg, null,
        )
    }

    private suspend fun shell(args: JsonObject): ToolResult {
        val cmd = args.str("cmd")?.trim().orEmpty()
        if (cmd.isEmpty()) throw ArgException("cmd required")
        if (cmd.length > 4000) throw ArgException("cmd is too long (4000 characters at most)")
        val kind = args.str("shell")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: "cmd"
        if (kind !in SHELLS) throw ArgException("shell must be cmd or powershell")
        val timeout = (args.int("timeout") ?: 8).coerceIn(1, 8)
        val out = pc.shell(cmd, kind, timeout).getOrElse { return unreachable(it) }
        val text = buildString {
            append("OK: ").append(kind).append(" command finished")
            append(if (out.exitCode != null) " (exit ${out.exitCode})" else " (no exit code)")
            val stdout = out.stdout.trimEnd()
            val stderr = out.stderr.trimEnd()
            if (stdout.isNotEmpty()) append("\n# Output\n").append(cap(stdout, MAX_OUTPUT))
            if (stderr.isNotEmpty()) append("\n# Errors\n").append(cap(stderr, MAX_ERRORS))
            if (stdout.isEmpty() && stderr.isEmpty()) append("\n(printed nothing)")
            if (out.exitCode != null && out.exitCode != 0) {
                append("\n# Next\nA non-zero exit is a failed command: read the error before trying it again a different way.")
            }
        }
        return ToolResult(text, null, null, null)
    }

    private suspend fun clipboard(args: JsonObject): ToolResult {
        val action = args.str("action")?.trim()?.lowercase().orEmpty()
        return when (action) {
            "read" -> {
                val clip = pc.clipboardGet().getOrElse { return unreachable(it) }
                val text = buildString {
                    append("OK: the PC clipboard holds ").append(clip.length).append(" characters")
                    if (clip.truncated) append(" (first ${clip.text.length} shown)")
                    append(".\n# Text\n").append(clip.text.ifEmpty { "(empty)" }.let { cap(it, MAX_CLIPBOARD) })
                }
                ToolResult(text, null, null, null)
            }
            "write" -> {
                val text = args.str("text").orEmpty()
                if (text.isEmpty()) throw ArgException("text required for action=write")
                if (text.length > CLIPBOARD_MAX) throw ArgException("text is too long (200,000 characters at most)")
                val done = pc.clipboardSet(text, args.bool("paste") ?: false).getOrElse { return unreachable(it) }
                act("put ${text.length} characters on the clipboard${if (args.bool("paste") == true) " and pasted them" else ""}", done, mentionDetail = false)
            }
            else -> throw ArgException("action must be read or write")
        }
    }

    // ---------------------------------------------------------------- files

    private suspend fun searchFiles(args: JsonObject): ToolResult {
        val query = args.str("query")?.trim().orEmpty()
        if (query.isEmpty()) throw ArgException("query required")
        val root = args.str("root")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: "desktop"
        if (root !in ROOTS) throw ArgException("root must be one of ${ROOTS.joinToString(", ")}")
        val max = (args.int("max") ?: 40).coerceIn(1, 200)
        val depth = (args.int("depth") ?: 4).coerceIn(1, 8)
        val found = pc.searchFiles(root, query, max, depth).getOrElse { return unreachable(it) }
        if (found.entries.isEmpty()) {
            return ToolResult(
                "OK: nothing under '$root' has '$query' in its name (scanned ${found.scanned} items). " +
                    "Try fewer words, another root, or a deeper search.",
                null, null, null,
            )
        }
        val text = StringBuilder("OK: ${found.count} match${if (found.count == 1) "" else "es"} under '$root'")
        if (found.truncated) text.append(" (more than shown; narrow the words)")
        for (e in found.entries) {
            text.append("\n- ").append(e.name)
            if (e.directory) text.append("/")
            text.append(" · ").append(e.rel.ifBlank { e.name })
            if (!e.directory) text.append(" · ").append(kb(e.size.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()))
            if (e.modified.isNotBlank()) text.append(" · ").append(e.modified)
        }
        text.append("\nOpen one with pc_files_open (root ").append(root).append(", path as shown).")
        return ToolResult(text.toString(), null, null, null)
    }

    private suspend fun openFile(args: JsonObject): ToolResult {
        val root = args.str("root")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: "downloads"
        if (root !in ROOTS) throw ArgException("root must be one of ${ROOTS.joinToString(", ")}")
        val path = args.str("path")?.trim().orEmpty()
        if (path.isEmpty()) throw ArgException("path required")
        val done = pc.openFile(root, path).getOrElse { return unreachable(it) }
        val opened = done.detail.ifBlank { path }
        return ToolResult(
            "OK: opened on the PC — $opened" + pictureLine(done, header = false),
            null, done.jpeg, null,
        )
    }

    // ---------------------------------------------------------------- shared

    /** One finished action's answer, with the PC's new screen when the agent sent one back. */
    private fun act(what: String, action: PcAction, mentionDetail: Boolean = true): ToolResult {
        val text = StringBuilder("OK: ").append(what)
        val detail = action.detail.trim()
        if (mentionDetail && detail.isNotEmpty() && detail !in what) text.append(" · ").append(detail)
        text.append(pictureLine(action))
        if (action.width > 0) remember(action.width, action.height)
        publish(action.jpeg, action.width, action.height)
        return ToolResult(text.toString(), null, action.jpeg, null)
    }

    /** The line about the picture in an action's answer, so the model knows whether it is looking at the new screen. */
    private fun pictureLine(action: PcAction, header: Boolean = true): String = when {
        action.jpeg != null && action.width > 0 ->
            "\n${if (header) "New PC screen" else "PC screen"} ${action.width}×${action.height} attached: " +
                coordinateHelp(action.width, action.height)
        action.jpeg != null -> "\nNew picture of the PC attached."
        action.unchanged -> "\nThe PC screen looks the same as the picture you already have."
        else -> ""
    }

    private fun coordinateHelp(width: Int, height: Int): String =
        "click with x 0..1 across and y 0..1 down (centre 0.5, 0.5); a number above 1 is read as a pixel of this " +
            "${width}×${height} picture."

    private fun remember(width: Int, height: Int) {
        if (width > 0 && height > 0) {
            shotWidth = width
            shotHeight = height
        }
    }

    /**
     * A point as the PC agent wants it: two fractions of the screen. A number above 1 is a pixel of the picture this
     * run last saw; before any picture, the monitor's own pixels are used, so it lands where the model meant instead
     * of at the far edge.
     */
    private suspend fun fraction(x: Double, y: Double): Pair<Double, Double> {
        if (x in 0.0..1.0 && y in 0.0..1.0) return x to y
        var width = shotWidth
        var height = shotHeight
        if (width <= 0 || height <= 0) {
            val health = pc.health().getOrNull()
            width = health?.screenWidth ?: 0
            height = health?.screenHeight ?: 0
            if (width > 0 && height > 0) {
                monitorWidth = width
                monitorHeight = height
            } else {
                width = monitorWidth
                height = monitorHeight
            }
        }
        if (width <= 0 || height <= 0) {
            // Nothing says what the pixels are: the agent clamps to 0..1, so a fraction is the only safe reading.
            return x.coerceIn(0.0, 1.0) to y.coerceIn(0.0, 1.0)
        }
        return (x / width).coerceIn(0.0, 1.0) to (y / height).coerceIn(0.0, 1.0)
    }

    /** "0.51, 0.44" — the fraction and, when the picture's size is known, the pixel it lands on. */
    private fun pt(x: Double, y: Double): String {
        // Locale.US: a comma decimal separator would read as two numbers to the model.
        val fractions = String.format(java.util.Locale.US, "%.3f, %.3f", x, y)
        if (shotWidth <= 0 || shotHeight <= 0) return fractions
        return "$fractions → ${(x * shotWidth).toInt()}, ${(y * shotHeight).toInt()} px"
    }

    private fun mode(value: String?): String = when (val key = value?.trim()?.lowercase().orEmpty()) {
        "", "turbo", "fast" -> "turbo"
        "balanced", "std" -> "balanced"
        "sharp", "high" -> "sharp"
        else -> throw ArgException("mode must be turbo, balanced or sharp, not '$key'")
    }

    private fun kb(bytes: Int): String = when {
        bytes <= 0 -> "0 KB"
        bytes < 1024 -> "$bytes B"
        else -> "${bytes / 1024} KB"
    }

    private fun cap(s: String, max: Int): String = if (s.length <= max) s else s.take(max) + "…"

    /**
     * The PC could not be reached: the user hears the likely cause (off, asleep, agent not running) and the model
     * knows nothing was done, so it can say so instead of pretending the click landed.
     */
    private fun unreachable(e: Throwable): ToolResult {
        pcOffline = true
        val advice = tr(
            "The PC may be off, asleep, or its remote agent (pc-agent.py) may not be running.",
            "PC가 꺼져 있거나 절전 상태이거나, 원격제어 에이전트(pc-agent.py)가 실행 중이 아닐 수 있어요.",
        )
        return ToolResult(
            "ERROR: nothing was done on the PC. ${e.message ?: e.toString()}\n$advice\n" +
                "Tell the user briefly in one short line: \"지금 PC가 절전/오프라인이야\", then carry on with the phone " +
                "work as usual — do not retry PC calls in a loop.",
            null, null, null,
        )
    }

    companion object {
        const val NAME_SCREEN = "pc_screen"
        const val NAME_CLICK = "pc_click"
        const val NAME_SCROLL = "pc_scroll"
        const val NAME_DRAG = "pc_drag"
        const val NAME_TYPE = "pc_type"
        const val NAME_HOTKEY = "pc_hotkey"
        const val NAME_WINDOWS = "pc_windows"
        const val NAME_WINDOW_ACTION = "pc_window_action"
        const val NAME_OPEN_URL = "pc_open_url"
        const val NAME_SHELL = "pc_shell"
        const val NAME_CLIPBOARD = "pc_clipboard"
        const val NAME_FILES_SEARCH = "pc_files_search"
        const val NAME_FILES_OPEN = "pc_files_open"
        // v0.0.84 pc-remote 3.7.0 bridge
        const val NAME_HEALTH = "pc_health"
        const val NAME_SHOT = "pc_screenshot"
        const val NAME_MOUSE = "pc_mouse"
        const val NAME_KEY = "pc_key"
        const val NAME_LAUNCH = "pc_launch_app"
        val MOUSE_ACTIONS = listOf("click", "double_click", "right_click", "move", "scroll", "drag")
        val COORD_MODES = listOf("norm", "screen")

        private val MODES = listOf("turbo", "balanced", "sharp")
        private val BUTTONS = listOf("left", "right", "double")
        private val WINDOW_ACTIONS = listOf("focus", "minimize", "maximize", "restore", "close")
        private val ENGINES = listOf("naver", "google")
        private val SHELLS = listOf("cmd", "powershell")
        private val CLIPBOARD_ACTIONS = listOf("read", "write")
        private val ROOTS = listOf("desktop", "downloads", "documents", "home", "pickleremote")

        /** The agent's own key names: letters and digits, so f5, esc, enter and win pass and nothing invented does. */
        private val KEY = Regex("""^[a-z0-9]{1,12}$""")

        private const val MAX_OUTPUT = 6_000
        private const val MAX_ERRORS = 2_000
        private const val MAX_CLIPBOARD = 4_000
        private const val CLIPBOARD_MAX = 200_000
    }
}

/** A tool argument that is an array of strings. */
private fun buildJsonArrayProp(description: String) = buildJsonObject {
    put("type", JsonPrimitive("array"))
    put("description", JsonPrimitive(description))
    put("items", buildJsonObject { put("type", JsonPrimitive("string")) })
}
