package com.phoneuse.ui.explore

import com.phoneuse.chat.Conversation
import com.phoneuse.routine.RoutineTemplates
import com.phoneuse.ui.chat.QUICK_ACTIONS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Explore offers: the six everyday errands, the routine templates, and the recent tasks, each with the
 * sentence a tap puts in the chat. */
class ExploreCatalogTest {

    @Test fun theScreenHasEverydayErrandsToTryNow() {
        val now = ExploreCatalog.now()
        assertEquals(QUICK_ACTIONS.size, now.size)
        assertTrue("Explore needs cards to press", now.size >= 4)
        assertEquals(now.size, now.map { it.id }.toSet().size)
        for (card in now) {
            assertTrue(card.title.isNotBlank())
            assertTrue(card.prompt.isNotBlank())
            assertFalse(card.routine)
        }
    }

    @Test fun everyRoutineTemplateIsOfferedAsAnAutomation() {
        val automations = ExploreCatalog.automations()
        assertEquals(RoutineTemplates.all.size, automations.size)
        assertTrue("Explore needs routine templates", automations.size >= 8)
        assertEquals(automations.size, automations.map { it.id }.toSet().size)
        for (card in automations) {
            assertTrue(card.routine)
            assertTrue(card.title.isNotBlank())
            assertTrue(card.prompt.isNotBlank())
            // The same template is not offered as both an errand and an automation.
            assertTrue(card.id.startsWith("routine:"))
        }
    }

    @Test fun theTwoSectionsDoNotRepeatASentence() {
        val prompts = (ExploreCatalog.now() + ExploreCatalog.automations()).map { it.prompt }
        assertEquals(prompts.size, prompts.toSet().size)
    }

    @Test fun aTapRunsTheCardInsteadOfStoppingInTheComposer() {
        // Every card the screen ships is a whole order: its tap goes straight to the run.
        for (card in ExploreCatalog.now() + ExploreCatalog.automations()) {
            assertEquals(card.title, ExploreCatalog.Tap.RUN, ExploreCatalog.tapAction(card))
            assertFalse(card.title, ExploreCatalog.needsComposer(ExploreCatalog.sentenceFor(card)))
        }
    }

    @Test fun onlyATemplateWithABlankWaitsInTheComposer() {
        // A blank no model can fill for the user keeps the sentence in the composer, with the caret at its end.
        assertTrue(ExploreCatalog.needsComposer("내일 {시간}에 알람 맞춰줘"))
        assertTrue(ExploreCatalog.needsComposer("여기서 [장소]까지 걸리는 시간"))
        assertTrue(ExploreCatalog.needsComposer("매주 ___요일 오후 8시에 정리해줘"))
        val blank = ExploreCatalog.Card(id = "t:1", title = "알람", detail = "", prompt = "{시간}에 알람")
        assertEquals(ExploreCatalog.Tap.COMPOSE, ExploreCatalog.tapAction(blank))
        // A plain sentence, and one that only mentions the time, runs.
        assertFalse(ExploreCatalog.needsComposer("내일 오전 7시에 알람 맞춰줘"))
        assertFalse(ExploreCatalog.needsComposer("루틴 만들어줘: 매일 날씨 알려줘"))
    }

    @Test fun aRoutineCardRunsAsARoutineRequest() {
        val routine = ExploreCatalog.automations().first()
        val sentence = ExploreCatalog.sentenceFor(routine)
        assertTrue(sentence.startsWith("루틴 만들어줘"))
        assertTrue(sentence.contains(routine.prompt))
        // An errand is run exactly as it is written on its card.
        val errand = ExploreCatalog.now().first()
        assertEquals(errand.prompt, ExploreCatalog.sentenceFor(errand))
    }

    @Test fun aTappedTemplateAsksForTheRoutine() {
        val prompt = "매일 7시에 날씨 알려줘"
        val sentence = ExploreCatalog.routineSentence(prompt)
        assertTrue(sentence.contains(prompt))
        assertTrue(sentence.startsWith("루틴 만들어줘"))
    }

    @Test fun theAppsPhoneOwnersUseEachHaveTheirOwnPage() {
        val groups = ExploreCatalog.apps()
        // The chips the screen shows: the everyday Korean apps, one page each.
        assertEquals(
            listOf("kakao", "kakaot", "baemin", "coupang", "navermap", "youtube", "danggeun", "naverpay", "toss", "melon", "instagram", "calendar"),
            groups.map { it.id },
        )
        assertEquals(groups.size, groups.map { it.id }.toSet().size)
        for (group in groups) {
            assertTrue(group.label.isNotBlank())
            assertTrue("${group.label} needs ideas", group.cards.size >= 3)
            assertEquals(group.cards.size, group.cards.map { it.id }.toSet().size)
            for (card in group.cards) {
                assertTrue(card.title.isNotBlank())
                assertTrue(card.detail.isNotBlank())
                // The order says which app it is for, so the run opens the right one.
                assertTrue(card.prompt, card.prompt.contains(group.label))
                // A tap runs it: no blank, no composer in between.
                assertEquals(card.title, ExploreCatalog.Tap.RUN, ExploreCatalog.tapAction(card))
            }
        }
        // Two pages never offer the same order twice.
        val prompts = groups.flatMap { it.cards }.map { it.prompt }
        assertEquals(prompts.size, prompts.toSet().size)
    }

    @Test fun theTwoSectionsDoNotRepeatAnAppIdea() {
        val errands = (ExploreCatalog.now() + ExploreCatalog.automations()).map { it.prompt }.toSet()
        for (card in ExploreCatalog.apps().flatMap { it.cards }) {
            assertFalse(card.prompt, card.prompt in errands)
        }
    }

    @Test fun theEverydaySituationsEachHaveTheirOwnPage() {
        val situations = ExploreCatalog.situations()
        // The five situations a day is lived in, each with its own chip.
        assertEquals(listOf("daily", "transit", "food", "used", "plans"), situations.map { it.id })
        for (situation in situations) {
            assertTrue(situation.label.isNotBlank())
            assertTrue("${situation.label} needs ideas", situation.cards.size >= 3)
            assertEquals(situation.cards.size, situation.cards.map { it.id }.toSet().size)
            for (card in situation.cards) {
                assertTrue(card.title.isNotBlank())
                assertTrue(card.detail.isNotBlank())
                assertFalse(card.routine)
                // A whole order: its tap runs it, and it names no blank only the user could fill.
                assertEquals(card.title, ExploreCatalog.Tap.RUN, ExploreCatalog.tapAction(card))
                assertFalse(card.prompt, ExploreCatalog.needsComposer(card.prompt))
            }
        }
        // No situation offers the same order twice, nor one the app pages or the two first sections already offer.
        val prompts = situations.flatMap { it.cards }.map { it.prompt }
        assertEquals(prompts.size, prompts.toSet().size)
        val elsewhere = (ExploreCatalog.now() + ExploreCatalog.automations()).flatMap { listOf(it.prompt) } +
            ExploreCatalog.apps().flatMap { it.cards }.map { it.prompt }
        for (prompt in prompts) assertFalse(prompt, prompt in elsewhere)
        // The chips stay one list of ids: a situation's id never shadows an app's.
        assertTrue(situations.none { s -> ExploreCatalog.apps().any { it.id == s.id } })
    }

    @Test fun theIdeasTabStillHasItsApps() {
        // The app pages the last build added stay, and the Korean services of this one (pay, bank, music, social,
        // calendar) are added beside them.
        assertEquals(12, ExploreCatalog.apps().size)
        assertEquals(ExploreCatalog.ALL, "all")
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
        // An untitled conversation is not a "recent task" worth showing.
        assertFalse(recent.any { it.title.isBlank() })
    }

    @Test fun recentIsEmptyWithNoConversations() {
        assertTrue(ExploreCatalog.recent(emptyList()).isEmpty())
        assertEquals(2, ExploreCatalog.recent(listOf(Conversation(1, "가", 1), Conversation(2, "나", 2))).size)
    }
}
