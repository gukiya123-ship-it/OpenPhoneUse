package com.phoneuse.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The owner's "데이지 헛발질 그만하게": a tap that did nothing twice on the same screen is dead, a new screen clears
 * the list, and a target is recognised through a few pixels of drift and a renumbered element.
 */
class AntiMisfireTest {

    @Test fun oneMissIsNotDeadAndTwoMakeItDead() {
        val d = DeadTargets()
        d.onScreen(1)
        val key = d.key("tap", "장바구니", 540, 1200)
        assertFalse(d.miss(key))
        assertFalse(d.isDead(key))
        assertTrue(d.miss(key))
        assertTrue(d.isDead(key))
        assertEquals(1, d.blockedCount())
    }

    @Test fun aNewScreenClearsEverything() {
        val d = DeadTargets()
        d.onScreen(1)
        val key = d.key("tap", "담기", 500, 900)
        d.miss(key)
        d.miss(key)
        assertTrue(d.isDead(key))
        d.onScreen(2)
        assertFalse(d.isDead(key))
        assertEquals(0, d.blockedCount())
    }

    @Test fun theSameElementAfterARenumberIsTheSameTarget() {
        val d = DeadTargets()
        d.onScreen(1)
        // The list was read again, so the element has a new number, but it is the same labelled button at the same
        // place (a few pixels of drift): the guard still knows it.
        val first = d.key("tap", "결제하기", 540, 1200)
        val again = d.key("tap", " 결제하기 ", 545, 1206)
        assertEquals(first, again)
        d.miss(first)
        d.miss(again)
        assertTrue(d.isDead(again))
        // A genuinely different place on the same screen is not blocked by it.
        assertFalse(d.isDead(d.key("tap", "결제하기", 300, 900)))
    }

    @Test fun aTapThatWorkedPutsTheTargetBack() {
        val d = DeadTargets()
        d.onScreen(1)
        val key = d.key("tap", "더보기", 100, 200)
        d.miss(key)
        d.hit(key)
        assertFalse(d.miss(key))
        assertFalse(d.isDead(key))
    }

    @Test fun resetForgetsTheOldScreen() {
        val d = DeadTargets()
        d.onScreen(7)
        val key = d.key("long_press", null, 10, 10)
        d.miss(key)
        d.miss(key)
        assertTrue(d.isDead(key))
        d.reset()
        assertFalse(d.isDead(key))
    }

    @Test fun theWarningsSayWhatToDoInstead() {
        assertTrue(AntiMisfire.unchangedWarning().contains("C-number"))
        assertTrue(AntiMisfire.deadRefusal("저장", 10, 20).contains("(10, 20)"))
        assertTrue(AntiMisfire.deadRefusal(null, 10, 20).contains("STOPPED"))
        assertTrue(AntiMisfire.blindTapNote().contains("OCR"))
        // v0.0.56: a tree-blind screen is tapped and told how to aim, never refused (v0.0.55 refused the tap).
        assertFalse(AntiMisfire.blindTapNote().startsWith("STOPPED"))
    }
}
