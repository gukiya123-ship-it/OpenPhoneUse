package com.phoneuse.ui.explore

import com.phoneuse.chat.Conversation
import com.phoneuse.routine.RoutineTemplates
import com.phoneuse.ui.chat.QUICK_ACTIONS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What 둘러보기 offers: the chips, Daisy's picks, and every card's one-tap sentence. */
class ExploreCatalogTest {

    @Test fun theChipsAreTheSixEverydayCategoriesPlusAll() {
        val ids = ExploreCatalog.categories().map { it.id }
        assertEquals(listOf("all", "benefit", "shopping", "travel", "plans", "life", "health"), ids)
        // Every chip has a name and a one-line hint; nothing is left to the screen to invent.
        for (c in ExploreCatalog.categories()) {
            assertTrue(c.label.isNotBlank())
            assertTrue(c.hint.isNotBlank())
        }
        // A full list is the first chip: opening the tab shows everything.
        assertEquals(ExploreCatalog.ALL, ids.first())
    }

    @Test fun everyCategoryHasCards() {
        for (c in ExploreCatalog.categories().filter { it.id != ExploreCatalog.ALL }) {
            assertTrue("${c.id} needs cards", ExploreCatalog.cards(c.id).isNotEmpty())
        }
    }

    @Test fun theAllChipShowsEveryCardOnce() {
        val all = ExploreCatalog.cards(ExploreCatalog.ALL)
        assertEquals(all.size, all.map { it.id }.toSet().size)
        // Every card names a chip that exists, so nothing falls out of the filtered views.
        val ids = ExploreCatalog.categories().map { it.id }.toSet()
        for (card in all) assertTrue("${card.id} has chip ${card.category}", card.category in ids)
        // The chips partition the whole list: their cards add up to the same identities.
        val perChip = ExploreCatalog.categories().filter { it.id != ExploreCatalog.ALL }
            .flatMap { c -> ExploreCatalog.cards(c.id).map { it.id } }
        assertEquals(all.map { it.id }.toSet(), perChip.toSet())
    }

    @Test fun daisysPicksAreTheFirstThreeAndRunInOneTap() {
        val picks = ExploreCatalog.recommended()
        assertEquals(3, picks.size)
        assertTrue(picks.all { it.id.startsWith("rec:") })
        // The picks are in the full list too, not a separate set that could drift.
        val all = ExploreCatalog.cards(ExploreCatalog.ALL).map { it.id }.toSet()
        for (p in picks) assertTrue(p.id in all)
        for (pick in picks) {
            assertTrue(pick.title.isNotBlank())
            assertTrue(pick.prompt.isNotBlank())
            assertEquals(ExploreCatalog.Tap.RUN, ExploreCatalog.tapAction(pick))
        }
    }

    @Test fun aCardListIsOneOrderPerTapAndNamesNoBlank() {
        for (card in ExploreCatalog.cards(ExploreCatalog.ALL)) {
            assertTrue(card.title.isNotBlank())
            assertTrue(card.detail.isNotBlank())
            assertTrue(card.prompt.isNotBlank())
            assertEquals(card.title, ExploreCatalog.Tap.RUN, ExploreCatalog.tapAction(card))
            assertFalse(card.prompt, ExploreCatalog.needsComposer(card.prompt))
        }
    }

    @Test fun hiddenCardsLeaveTheListAndComeBackWhenUnhidden() {
        val all = ExploreCatalog.cards(ExploreCatalog.ALL)
        val removed = all.first()
        val hidden = ExploreCatalog.cards(ExploreCatalog.ALL, hidden = setOf(removed.id))
        assertEquals(all.size - 1, hidden.size)
        assertFalse(hidden.any { it.id == removed.id })
        // Removing an id that does not exist changes nothing.
        assertEquals(all.size, ExploreCatalog.cards(ExploreCatalog.ALL, setOf("nope")).size)
        assertEquals(all.size, ExploreCatalog.cards(ExploreCatalog.ALL, emptySet()).size)
    }

    @Test fun theQuickActionsAndRoutineTemplatesAreInTheList() {
        val prompts = ExploreCatalog.cards(ExploreCatalog.ALL).map { it.prompt }.toSet()
        for (qa in QUICK_ACTIONS) assertTrue(qa.prompt, qa.prompt in prompts)
        for (t in RoutineTemplates.all) assertTrue(t.draft.prompt, t.draft.prompt in prompts)
        // A routine template still asks for a routine when tapped.
        val routine = ExploreCatalog.automations().first()
        assertTrue(ExploreCatalog.sentenceFor(routine).startsWith("루틴 만들어줘"))
    }

    @Test fun onlyATemplateWithABlankWaitsInTheComposer() {
        assertTrue(ExploreCatalog.needsComposer("내일 {시간}에 알람 맞춰줘"))
        assertTrue(ExploreCatalog.needsComposer("여기서 [장소]까지 걸리는 시간"))
        assertTrue(ExploreCatalog.needsComposer("매주 ___요일 오후 8시에 정리해줘"))
        val blank = ExploreCatalog.Card(id = "t:1", title = "알람", detail = "", prompt = "{시간}에 알람")
        assertEquals(ExploreCatalog.Tap.COMPOSE, ExploreCatalog.tapAction(blank))
        assertFalse(ExploreCatalog.needsComposer("내일 오전 7시에 알람 맞춰줘"))
    }

    @Test fun recentTasksAreNewestFirstOnePerTopicAndLimited() {
        val conversations = listOf(
            Conversation(5, "택배 조회", 500),
            Conversation(4, "택배 조회", 400),
            Conversation(3, " ", 300),
            Conversation(2, "오늘 일정", 200),
            Conversation(1, "지난 대화", 100),
        )
        val recent = ExploreCatalog.recent(conversations, limit = 3)
        assertEquals(listOf(5L, 2L, 1L), recent.map { it.id })
        assertFalse(recent.any { it.title.isBlank() })
    }

    @Test fun everyHealthCardAsksThePhoneForSomethingReal() {
        val health = ExploreCatalog.cards("health")
        assertTrue(health.size >= 4)
        for (card in health) {
            assertEquals("health", card.category)
            assertTrue(card.prompt, card.prompt.contains("줘"))
        }
    }
}
