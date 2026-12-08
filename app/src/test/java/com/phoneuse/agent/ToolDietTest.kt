package com.phoneuse.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which tool families a request brings along: too few tools is a lost capability, too many is a wrong pick. */
class ToolDietTest {
    private fun groups(message: String) = ToolDiet.groups(message)

    @Test fun aScreenTaskDoesNotCarryFileCallOrSwitchTools() {
        val g = groups("쿠팡에서 무선 이어폰 최저가 찾아서 장바구니에 담아줘")
        assertFalse(ToolDiet.allows("list_dir", g))
        assertFalse(ToolDiet.allows("send_sms", g))
        assertFalse(ToolDiet.allows("flashlight", g))
        assertFalse(ToolDiet.allows("photos_find", g))
        // The screen, memory and every common ask stay.
        assertTrue(ToolDiet.allows("tap", g))
        assertTrue(ToolDiet.allows("set_alarm", g))
        assertTrue(ToolDiet.allows("get_location", g))
        assertTrue(ToolDiet.allows("finish", g))
        assertTrue(ToolDiet.allows("remember", g))
        assertTrue(ToolDiet.allows("mcp__notion__search", g))
    }

    @Test fun aFileRequestKeepsTheFileTools() {
        val g = groups("다운로드 폴더 정리해줘")
        assertTrue(ToolDiet.allows("move_files", g))
        assertTrue(ToolDiet.allows("list_dir", g))
        assertFalse(ToolDiet.allows("send_sms", g))
    }

    @Test fun aMessageKeepsTheMessagingAndPeopleTools() {
        val g = groups("엄마한테 문자로 내일 저녁에 간다고 보내줘")
        assertTrue(ToolDiet.allows("send_sms", g))
        assertTrue(ToolDiet.allows("find_contact", g))
        assertFalse(ToolDiet.allows("trash_files", g))
    }

    @Test fun photosAndSwitchesComeWithTheirWords() {
        assertTrue(ToolDiet.allows("photos_find", groups("지난달 제주도에서 찍은 사진 찾아줘")))
        assertTrue(ToolDiet.allows("flashlight", groups("손전등 좀 켜줘 지금 너무 어두워서")))
        assertTrue(ToolDiet.allows("make_routine", groups("충전기 꽂으면 매일 알려줘")))
    }

    @Test fun anAlarmOrAReminderNeedsNoFamilyOfItsOwn() {
        // Dates and alarms are common enough to be always there, so the words need not be read.
        val g = groups("오늘 오후에 무슨 일정 있어?")
        assertTrue(ToolDiet.allows("calendar_list", g))
        assertTrue(ToolDiet.allows("remind_at", g))
        assertFalse(ToolDiet.allows("list_dir", g))
    }

    @Test fun aShortFollowUpKeepsEverything() {
        // Nothing in these words says what the run needs, so a capability is not taken away on a guess.
        for (message in listOf("그거 해줘", "do it", "응", "")) {
            val g = groups(message)
            assertTrue(message, ToolDiet.allows("list_dir", g))
            assertTrue(message, ToolDiet.allows("send_sms", g))
        }
    }

    @Test fun englishAsksWorkTheSameWay() {
        val g = groups("clean up my downloads folder")
        assertTrue(ToolDiet.allows("move_file", g))
        assertFalse(ToolDiet.allows("set_volume", g))
        val chat = groups("what is the weather like in Busan tomorrow")
        assertFalse(ToolDiet.allows("trash_files", chat))
        assertTrue(ToolDiet.allows("get_location", chat))
    }
}
