package com.phoneuse.agent

import com.phoneuse.chat.ConversationSearch
import com.phoneuse.memory.InMemoryMemoryStore
import com.phoneuse.model.ToolSpec
import com.phoneuse.phone.AlarmSource
import com.phoneuse.phone.AlarmTool
import com.phoneuse.phone.CalendarSource
import com.phoneuse.phone.CalendarTool
import com.phoneuse.phone.CallLogSource
import com.phoneuse.phone.CallLogTool
import com.phoneuse.phone.CallSource
import com.phoneuse.phone.CallTool
import com.phoneuse.phone.ContactAdder
import com.phoneuse.phone.ContactWriter
import com.phoneuse.phone.ContactsSource
import com.phoneuse.phone.ContactsTool
import com.phoneuse.phone.ControlsSource
import com.phoneuse.phone.ControlsTool
import com.phoneuse.phone.LocationSource
import com.phoneuse.phone.LocationTool
import com.phoneuse.phone.NotificationSource
import com.phoneuse.phone.NotificationTool
import com.phoneuse.phone.PhotoSource
import com.phoneuse.phone.PhotosTool
import com.phoneuse.phone.PlaceSearch
import com.phoneuse.phone.RecipientResolver
import com.phoneuse.phone.SmsSource
import com.phoneuse.phone.SmsTool
import com.phoneuse.pc.PcRemote
import com.phoneuse.routine.ReminderScheduler
import com.phoneuse.screen.ScreenSnapshot
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.lang.reflect.Proxy
import java.security.MessageDigest

/**
 * Pins the tool list the model sees: names, order, descriptions and schemas. They are part of the prompt and
 * its cache, so a refactor of how tools are declared must not change a byte of them. When a tool really
 * changes, update the expected names and hashes here on purpose.
 */
class ToolSpecsPinTest {
    /** A source that is never called: the tools are only built so that their specs are offered. */
    private inline fun <reified T> stub(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, _, _ -> null } as T

    private fun device() = FakeDeviceController(listOf(ScreenSnapshot("com.app", 1080, 2400, emptyList())))

    private val connector = object : ConnectorTools {
        override val specs = listOf(ToolSpec("mcp__notion__search", "Search", JsonObject(emptyMap())))
        override fun handles(name: String) = name == "mcp__notion__search"
        override suspend fun call(name: String, args: JsonObject, gate: UserGate) = ToolResult("", null, null, null)
    }

    /** Every optional part present: the longest tool list a run can have. */
    private fun full() = ToolExecutor(
        device(), FakeUserGate(),
        memory = MemoryAccess(InMemoryMemoryStore(), ConversationSearch { _, _, _ -> emptyList() }),
        phone = PhoneAccess(
            LocationTool(stub<LocationSource>()), stub<PlaceSearch>(), stub<ReminderScheduler>(),
            contacts = ContactsTool(stub<ContactsSource>()),
            calendar = CalendarTool(stub<CalendarSource>()) { emptyList() },
            alarms = AlarmTool(stub<AlarmSource>()),
            photos = PhotosTool(stub<PhotoSource>(), null, { emptyList() }),
            calls = CallTool(stub<CallSource>(), RecipientResolver(stub<ContactsSource>())),
            controls = ControlsTool(stub<ControlsSource>()),
            callLog = CallLogTool(stub<CallLogSource>()),
            contactAdder = ContactAdder(stub<ContactWriter>()),
        ),
        connectors = connector,
        messaging = MessagingAccess(NotificationTool(stub<NotificationSource>()), SmsTool(stub<SmsSource>())),
        routines = RoutineAccess(null, null),
        // Settings › PC 원격제어: the three pc_aside tools join the list only when a PC is set up.
        pc = stub<PcRemote>(), confirmSend = true
    )

    private fun hash(specs: List<ToolSpec>): String {
        val text = specs.joinToString("\u0002") { "${it.name}\u0001${it.description}\u0001${it.parameters}" }
        return MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    @Test fun fullToolListIsPinned() {
        val specs = full().specs
        assertEquals(FULL_NAMES, specs.map { it.name })
        assertEquals("full list hash", FULL_HASH, hash(specs))
    }

    @Test fun noToolTellsTheModelToWriteKorean() {
        for (s in full().specs) assertFalse(s.name, "${s.description}${s.parameters}".contains("in Korean"))
    }

    @Test fun bareToolListIsPinned() {
        val specs = ToolExecutor(device(), FakeUserGate(), confirmSend = true).specs
        assertEquals(BARE_NAMES, specs.map { it.name })
        assertEquals("bare list hash", BARE_HASH, hash(specs))
    }

    private companion object {
        val BARE_NAMES = listOf(
            "tap", "long_press", "type_text", "scroll", "scroll_until", "swipe", "pinch", "pinch_out", "pinch_in", "rotate", "two_finger_swipe", "press_key", "open_app", "open_uri", "list_apps",
            "screenshot", "drag", "wait_for", "wait", "batch", "batch_actions", "delegate", "get_screen",
            "list_dir", "search_files", "file_info", "mkdir", "move_file", "move_files", "copy_file", "rename_file", "trash_files",
            "ask_user", "hand_to_user", "open_route", "show_card", "finish", "update_plan",
            "korea_apps", "guide_screen", "guide_mode", "clear_guide", "system_shortcut",
        )
        val FULL_NAMES = listOf(
            "tap", "long_press", "type_text", "scroll", "scroll_until", "swipe", "pinch", "pinch_out", "pinch_in", "rotate", "two_finger_swipe", "press_key", "open_app", "open_uri", "list_apps",
            "screenshot", "drag", "wait_for", "wait", "batch", "batch_actions", "delegate", "get_screen",
            "list_dir", "search_files", "file_info", "mkdir", "move_file", "move_files", "copy_file", "rename_file", "trash_files",
            "ask_user", "hand_to_user",
            "remember", "forget", "recall", "search_conversations",
            "get_location", "geocode", "open_route", "remind_at", "find_contact", "call", "calendar_list", "calendar_add",
            "next_alarm", "set_alarm", "set_timer", "photos_find", "photos_look", "photos_album", "set_wallpaper",
            "make_routine", "show_card", "finish",
            "notifications_recent", "dismiss_notifications", "sms_search", "send_sms",
            "update_plan",
            "flashlight", "set_volume", "media_control", "device_status", "recent_calls", "add_contact",
            "korea_apps", "guide_screen", "guide_mode", "clear_guide", "system_shortcut",
            "pc_aside", "pc_open_link", "pc_aside_status", "pc_aside_stop", "pc_aside_run",
            "pc_screen", "pc_click", "pc_scroll", "pc_drag", "pc_type", "pc_hotkey", "pc_windows",
            "pc_window_action", "pc_open_url", "pc_shell", "pc_clipboard", "pc_files_search", "pc_files_open",
            "pc_health", "pc_screenshot", "pc_mouse", "pc_key", "pc_launch_app",
            "mcp__notion__search",
        )
        // v0.0.69: hand_to_user no longer offers himself for a password, card or payment (only a fingerprint sensor),
        // and calendar_add / photos_album save with confirmed=true, so both lists moved on purpose.
        // v0.0.67: the direct PC tools (pc_screen … pc_files_open) join the PC ones when a PC is set up, so the full
        // list and its hash moved on purpose; a phone with no PC keeps the bare list, byte for byte.
        // v0.0.59: korea_apps names 32 apps now (지그재그·컬리 added), so the two hashes moved on purpose.
        // v0.0.53: pc_open_link (the phone's link opened on the PC) joins the PC tools, and show_card gains the
        // receipt kind (title, app, lines, total, rerun), so both lists moved on purpose.
        // v0.0.80: clear_guide joins the guide tools and guide_screen gains the ink shapes (circle, arrow, text, line),
        // and open_uri's description names file:// URIs, so both pinned lists and their hashes moved on purpose.
        // v0.0.73: guide_screen and guide_mode (pointing at the screen instead of pressing it) join the list just above
        // the system shortcuts, and pinch_out / pinch_in are the pinch gesture with its direction in the tool's name,
        // so both pinned lists and their hashes moved on purpose.
        // v0.0.84: pc_health, pc_screenshot, pc_mouse, pc_key, pc_launch_app and pc_aside_run join the PC tools
        // (pc-remote 3.7.0 bridge), so the full list and its hash moved on purpose.
        const val BARE_HASH = "6b2f9b69d8dfbada7c5d235cde4ed620df746ab5b1f43a40d2eb6eee5232e80b"
        const val FULL_HASH = "21c40da36666ad3c94450f27bec02ec7627cbb6596849da4865d28073232256e"
    }
}
