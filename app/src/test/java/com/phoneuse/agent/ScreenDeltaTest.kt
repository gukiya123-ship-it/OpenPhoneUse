package com.phoneuse.agent

import com.phoneuse.screen.CompressedScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenDeltaTest {
    private fun screen(text: String, pkg: String = "com.app") = CompressedScreen(
        text = text, elements = emptyMap(), labels = emptyMap(), packageName = pkg, fullLabels = emptyMap(),
        displayWidth = 1080, displayHeight = 2400,
    )

    @Test fun anUnchangedScreenSaysTheStepDidNothing() {
        val before = screen("app: com.app\n[1] Button \"A\"")
        val after = screen("app: com.app\n[1] Button \"A\"")
        val delta = ScreenJournal.delta(before, after)!!
        assertTrue(delta, delta.startsWith("Δ unchanged"))
        assertTrue(delta, delta.contains("Do not send it again"))
    }

    @Test fun digitsAloneDoNotCountAsAChange() {
        val delta = ScreenJournal.delta(screen("남은 시간 0:12"), screen("남은 시간 0:13"))!!
        assertTrue(delta, delta.startsWith("Δ unchanged"))
    }

    @Test fun anotherScreenIsAChange() {
        assertTrue(ScreenJournal.delta(screen("[1] A"), screen("[1] A\n[2] B"))!!.startsWith("Δ screen changed"))
        assertTrue(ScreenJournal.delta(screen("[1] A"), screen("[1] A", pkg = "com.other"))!!.contains("com.other"))
    }

    @Test fun nothingToCompareMeansNoLine() {
        assertNull(ScreenJournal.delta(null, screen("[1] A")))
    }
}
