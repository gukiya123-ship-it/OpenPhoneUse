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

    @Test fun aTappedTemplateAsksForTheRoutine() {
        val prompt = "매일 7시에 날씨 알려줘"
        val sentence = ExploreCatalog.routineSentence(prompt)
        assertTrue(sentence.contains(prompt))
        assertTrue(sentence.startsWith("루틴 만들어줘"))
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
