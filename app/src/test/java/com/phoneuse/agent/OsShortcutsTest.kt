package com.phoneuse.agent

import com.phoneuse.screen.CompressedScreen
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The system intents: what each one sends, and that none of them sends, calls, saves or pays by itself — they open
 * the dialer, the message, the editor, the map, ready for the person's press.
 */
class OsShortcutsTest {
    private fun args(vararg pairs: Pair<String, Any>): JsonObject = buildJsonObject {
        for ((key, value) in pairs) {
            when (value) {
                is Int -> put(key, value)
                is Long -> put(key, value)
                is Boolean -> put(key, value)
                is Double -> put(key, value)
                else -> put(key, value.toString())
            }
        }
    }

    private fun build(action: String, args: JsonObject): ShortcutIntent =
        OsShortcuts.build(action, args).getOrThrow()

    @Test fun aDialOpensTheDialerWithTheNumber() {
        val dial = build("dial", args("number" to "010-1234-5678"))
        assertEquals("android.intent.action.DIAL", dial.action)
        assertEquals("tel:01012345678", dial.data)
        assertTrue(dial.extras.isEmpty())
        // A country code and brackets survive as the dialer needs them.
        assertEquals("tel:+821012345678", build("dial", args("number" to "+82 (10) 1234-5678")).data)
    }

    @Test fun aTextOpensUnsentWithItsWords() {
        val sms = build("compose_sms", args("to" to "010-1234-5678", "body" to "늦어서 미안해"))
        assertEquals("android.intent.action.VIEW", sms.action)
        assertEquals("smsto:01012345678", sms.data)
        assertEquals("늦어서 미안해", sms.extras[OsShortcuts.EXTRA_SMS_BODY])
        // Without words it is still a new text to the number, not a send.
        assertTrue(build("compose_sms", args("to" to "01012345678")).extras.isEmpty())
    }

    @Test fun aNameFindsTheContactCard() {
        val contact = build("contact", args("name" to "엄마"))
        assertEquals("android.intent.action.VIEW", contact.action)
        assertTrue(contact.data!!.startsWith("content://com.android.contacts/data/phones/filter/"))
        assertTrue(contact.data!!.endsWith("%EC%97%84%EB%A7%88"))
    }

    @Test fun aWebAddressGetsAScheme() {
        assertEquals("https://www.coupang.com", build("web", args("url" to "www.coupang.com")).data)
        assertEquals("https://a.com", build("web", args("url" to "https://a.com")).data)
        assertTrue(OsShortcuts.build("web", args("url" to "not an address")).isFailure)
    }

    @Test fun aMapAndARouteUseTheConfirmableIntents() {
        val map = build("map", args("lat" to 37.5, "lng" to 127.0, "name" to "역삼역"))
        assertEquals("android.intent.action.VIEW", map.action)
        assertTrue(map.data!!.startsWith("geo:37.5,127?q="))
        val nav = build("navigate", args("lat" to 37.5, "lng" to 127.0))
        assertEquals("google.navigation:q=37.5,127", nav.data)
        // Coordinates without the trailing .0, which some map apps read badly.
        assertEquals("geo:37,127?q=37%2C127", build("map", args("lat" to 37.0, "lng" to 127.0)).data)
        assertTrue(OsShortcuts.build("map", args("lat" to 200.0, "lng" to 0.0)).isFailure)
    }

    @Test fun anAlarmAndATimerSkipTheClockAppsUi() {
        val alarm = build("alarm", args("hour" to 7, "minute" to 30, "label" to "기상"))
        assertEquals("android.intent.action.SET_ALARM", alarm.action)
        assertEquals(7, alarm.extras[OsShortcuts.EXTRA_ALARM_HOUR])
        assertEquals(30, alarm.extras[OsShortcuts.EXTRA_ALARM_MINUTES])
        assertEquals(true, alarm.extras[OsShortcuts.EXTRA_ALARM_SKIP_UI])
        assertEquals("기상", alarm.extras[OsShortcuts.EXTRA_ALARM_MESSAGE])
        val timer = build("timer", args("seconds" to 600))
        assertEquals("android.intent.action.SET_TIMER", timer.action)
        assertEquals(600, timer.extras[OsShortcuts.EXTRA_ALARM_LENGTH])
        assertTrue(OsShortcuts.build("alarm", args("hour" to 24, "minute" to 0)).isFailure)
        assertTrue(OsShortcuts.build("timer", args("seconds" to 0)).isFailure)
    }

    @Test fun aCalendarEventOpensTheEditorWithItsTimes() {
        val event = build("calendar", args("title" to "치과", "start" to "2026-12-11T15:00", "end" to "2026-12-11T16:00", "location" to "역삼"))
        assertEquals("android.intent.action.INSERT", event.action)
        assertEquals(OsShortcuts.CALENDAR_EVENTS, event.data)
        assertEquals("치과", event.extras[OsShortcuts.EXTRA_CAL_TITLE])
        assertEquals("역삼", event.extras[OsShortcuts.EXTRA_CAL_LOCATION])
        val begin = event.extras[OsShortcuts.EXTRA_CAL_BEGIN] as Long
        val end = event.extras[OsShortcuts.EXTRA_CAL_END] as Long
        assertEquals(60 * 60 * 1000L, end - begin)
        // A start alone still ends an hour later.
        val short = build("calendar", args("title" to "회의", "start" to "2026-12-11T09:00"))
        assertEquals(60 * 60 * 1000L, (short.extras[OsShortcuts.EXTRA_CAL_END] as Long) - (short.extras[OsShortcuts.EXTRA_CAL_BEGIN] as Long))
        assertTrue(OsShortcuts.build("calendar", args("title" to "x", "start" to "tomorrow")).isFailure)
    }

    @Test fun sharingAndStorePages() {
        val share = build("share", args("text" to "이거 봐", "subject" to "링크"))
        assertEquals("android.intent.action.SEND", share.action)
        assertEquals("이거 봐", share.extras["android.intent.extra.TEXT"])
        assertEquals("링크", share.extras["android.intent.extra.SUBJECT"])
        val page = build("app_page", args("package" to "com.kakao.talk"))
        assertEquals("market://details?id=com.kakao.talk", page.data)
        assertTrue(OsShortcuts.build("app_page", args("package" to "카카오톡")).isFailure)
        val settings = build("app_notifications", args("package" to "com.kakao.talk"))
        assertEquals("android.settings.APP_NOTIFICATION_SETTINGS", settings.action)
    }

    @Test fun aBadActionOrAMissingArgumentIsAnError() {
        assertTrue(OsShortcuts.build("teleport", JsonObject(emptyMap())).isFailure)
        assertTrue(OsShortcuts.build("dial", JsonObject(emptyMap())).isFailure)
        assertTrue(OsShortcuts.build("dial", args("number" to "12")).isFailure)
        assertNull(OsShortcuts.parseTime("2026-12-11"))
    }

    @Test fun theModuleSendsItAndShowsTheScreenItLandedOn() {
        var sent: ShortcutIntent? = null
        val module = SystemShortcutModule { spec -> sent = spec; true }
        val context = object : ToolContext {
            override val screen: CompressedScreen? = null
            override suspend fun settled(head: String, afterTool: String?, launched: String?) =
                ToolResult("$head\n\n# Screen\n(다이얼러)", null, null, null)
        }
        val result = kotlinx.coroutines.runBlocking {
            module.run(OsShortcuts.TOOL, args("action" to "dial", "number" to "010-1234-5678"), context)
        }
        assertTrue(result.output.startsWith("OK: Dialer with 01012345678"))
        assertTrue(result.output.contains("# Screen"))
        assertEquals("tel:01012345678", sent?.data)
    }

    @Test fun aPhoneWithNoAppForItSaysSo() {
        val module = SystemShortcutModule { false }
        val context = object : ToolContext {
            override val screen: CompressedScreen? = null
            override suspend fun settled(head: String, afterTool: String?, launched: String?) =
                ToolResult(head, null, null, null)
        }
        val result = kotlinx.coroutines.runBlocking {
            module.run(OsShortcuts.TOOL, args("action" to "timer", "seconds" to 60), context)
        }
        assertTrue(result.output.startsWith("ERROR: 이 폰에서"))
    }

    @Test fun theToolIsOneShortcutPerCall() {
        assertEquals(1, SystemShortcutModule { true }.specs.size)
        assertEquals(OsShortcuts.TOOL, SystemShortcutModule { true }.specs.single().name)
        // Every action the description offers can actually be built.
        for (action in OsShortcuts.ACTIONS) {
            val sample: JsonObject = when (action) {
                "dial" -> args("number" to "01012345678")
                "compose_sms" -> args("to" to "01012345678")
                "contact" -> args("name" to "엄마")
                "web" -> args("url" to "a.com")
                "search" -> args("query" to "날씨")
                "map", "navigate" -> args("lat" to 37.5, "lng" to 127.0)
                "alarm" -> args("hour" to 7, "minute" to 0)
                "timer" -> args("seconds" to 60)
                "calendar" -> args("title" to "회의", "start" to "2026-12-11T09:00")
                "share" -> args("text" to "hi")
                else -> args("package" to "com.kakao.talk")
            }
            assertTrue(action, OsShortcuts.build(action, sample).isSuccess)
        }
    }
}
