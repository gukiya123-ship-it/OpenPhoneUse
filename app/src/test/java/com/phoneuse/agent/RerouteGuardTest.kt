package com.phoneuse.agent

import com.phoneuse.model.InputItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The same step failing twice is refused a third time (v0.0.74). */
class RerouteGuardTest {
    private fun call(name: String, args: String) = InputItem.FunctionCall("c1", name, args)

    @Test fun oneFailureIsNotEnough() {
        val g = RerouteGuard()
        val tap = call("tap", """{"index":3}""")
        g.after(tap, "com.app", failed = true)
        assertNull(g.block(tap, "com.app"))
        g.after(tap, "com.app", failed = true)
        assertNotNull(g.block(tap, "com.app"))
    }

    @Test fun aDifferentTargetIsADifferentStep() {
        val g = RerouteGuard()
        val first = call("tap", """{"index":3}""")
        repeat(2) { g.after(first, "com.app", failed = true) }
        assertNotNull(g.block(first, "com.app"))
        // Another element on the same screen is a new route and may run.
        assertNull(g.block(call("tap", """{"index":4}"""), "com.app"))
        // So is the same element in another app.
        assertNull(g.block(first, "com.other"))
    }

    @Test fun aSuccessClearsTheCount() {
        val g = RerouteGuard()
        val tap = call("tap", """{"index":3}""")
        g.after(tap, "com.app", failed = true)
        g.after(tap, "com.app", failed = false)
        assertEquals(0, g.count(g.key(tap, "com.app")))
        g.after(tap, "com.app", failed = true)
        assertNull(g.block(tap, "com.app"))
    }

    @Test fun finishAndQuestionsAreNeverBlocked() {
        val g = RerouteGuard()
        for (name in listOf("finish", "ask_user", "hand_to_user")) {
            val c = call(name, "{}")
            repeat(3) { g.after(c, "com.app", failed = true) }
            assertNull(name, g.block(c, "com.app"))
        }
    }

    @Test fun theBlockNoteNamesTheNextRoutes() {
        val g = RerouteGuard()
        val open = call("open_app", """{"package":"com.app"}""")
        repeat(2) { g.after(open, "com.app", failed = true) }
        val note = g.block(open, "com.app")!!
        assertTrueStartsWithError(note)
        // The app's route for an app open is another app or a deep link, in the app's language.
        assertTrue(note, note.contains("open_uri") || note.contains("딥링크") || note.contains("deep link") || note.contains("다른 앱"))
    }

    @Test fun aKeyNamesTheTargetOnce() {
        val g = RerouteGuard()
        val a = call("tap", """{"index":3,"label":"결제"}""")
        val b = call("tap", """{"index":3}""")
        assertEquals(g.key(a, "com.app"), g.key(b, "com.app"))
        assertTrue(g.key(a, "com.app").startsWith("tap|com.app|index=3"))
    }

    private fun assertTrueStartsWithError(text: String) {
        assertEquals("ERROR", text.substringBefore(":"))
    }
}
