package com.phoneuse.overlay

import com.phoneuse.playbook.KoreaAppGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The chips over the order field: three per kind of app, the generic set on a home screen, and a routine chip. */
class OneTapChipsTest {
    @Test fun aMessengerOffersARepliesDraftAnEventAndASummary() {
        val chips = OneTapChips.forPackage("com.kakao.talk")
        assertEquals(listOf(ChipKind.REPLY_DRAFT, ChipKind.ADD_EVENT, ChipKind.SUMMARIZE_CHAT), chips.map { it.kind })
        assertEquals(listOf("답장 초안", "일정 등록", "대화 요약"), chips.map { it.label })
        // The request behind a chip is a whole task, not a fragment.
        assertTrue(chips[0].prompt.contains("보내지는 말고"))
    }

    @Test fun aShopOffersPriceReviewsAndTheCart() {
        assertEquals(listOf(ChipKind.LOWEST_PRICE, ChipKind.REVIEW_SUMMARY, ChipKind.ADD_TO_CART), OneTapChips.forPackage("com.coupang.mobile").map { it.kind })
        // A delivery app is a shop with food in it.
        assertEquals(ChipKind.ADD_TO_CART, OneTapChips.forPackage("com.sampleapp").first { it.kind == ChipKind.ADD_TO_CART }.kind)
        assertTrue(OneTapChips.forPackage("com.sampleapp").first { it.kind == ChipKind.ADD_TO_CART }.prompt.contains("결제는 하지 말고"))
    }

    @Test fun aMapOffersTheWayFoodAndTheTimetable() {
        assertEquals(listOf(ChipKind.DIRECTIONS, ChipKind.NEARBY_FOOD, ChipKind.TIMETABLE), OneTapChips.forPackage("com.nhn.android.nmap").map { it.kind })
        assertEquals(ChipKind.TIMETABLE, OneTapChips.forPackage("com.korail.talk").last().kind)
    }

    @Test fun contentAppsOfferASummaryANoteAndMore() {
        assertEquals(listOf(ChipKind.KEY_POINTS, ChipKind.SAVE_MEMO, ChipKind.FIND_RELATED), OneTapChips.forPackage("com.google.android.youtube").map { it.kind })
        // A browser outside the registry reads as content too.
        assertEquals(ChipKind.KEY_POINTS, OneTapChips.forPackage("com.android.chrome").first().kind)
    }

    @Test fun aHomeScreenGetsTheGenericSet() {
        val chips = OneTapChips.forPackage(null)
        assertEquals(listOf(ChipKind.SCREEN_SUMMARY, ChipKind.DO_IT, ChipKind.SAVE_ROUTINE), chips.map { it.kind })
        // With no finished task there is nothing to save as a routine.
        assertEquals(listOf(ChipKind.SCREEN_SUMMARY, ChipKind.DO_IT), OneTapChips.generic(hasLastTask = false).map { it.kind })
        // An app the phone knows nothing about is generic as well.
        assertEquals(chips.map { it.kind }, OneTapChips.forPackage("com.example.unknown").map { it.kind })
    }

    @Test fun theRoutineChipPointsAtTheRoutineModule() {
        val chip = OneTapChips.generic().last()
        assertEquals(ChipKind.SAVE_ROUTINE, chip.kind)
        assertTrue(chip.prompt.contains("루틴"))
        assertTrue(chip.prompt.contains("카드"))
    }

    @Test fun theModesAreOneRowOfWholeChains() {
        val modes = OneTapChips.modes()
        assertEquals(listOf(ChipKind.MODE_STUDY, ChipKind.MODE_AWAY, ChipKind.MODE_SLEEP), modes.map { it.kind })
        // Each one asks for its chain in a single request, so one task carries every step of it.
        assertTrue(modes[0].prompt.contains("타이머"))
        assertTrue(modes[1].prompt.contains("날씨"))
        assertTrue(modes[2].prompt.contains("알람"))
        for (m in modes) assertTrue(m.kind.name, m.prompt.length > 80)
        // The generic set itself stays three chips; the modes are their own row.
        assertEquals(3, OneTapChips.generic().size)
    }

    @Test fun everyKindHasWordsInBothLanguages() {
        for (kind in ChipKind.entries) {
            assertTrue(kind.name, kind.label.isNotBlank())
            assertTrue(kind.name, kind.label != kind.name)
            assertTrue(kind.name, kind.prompt.isNotBlank())
            assertTrue(kind.name, kind.prompt.length > kind.label.length)
        }
        // Three chips at most, so the sheet stays a sheet.
        for (group in listOf<KoreaAppGroup?>(null) + KoreaAppGroup.entries) {
            assertTrue(OneTapChips.forGroup(group).size in 1..3)
        }
    }
}
