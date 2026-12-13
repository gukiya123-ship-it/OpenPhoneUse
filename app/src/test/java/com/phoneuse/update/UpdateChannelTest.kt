package com.phoneuse.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A personal build keeps its keys: the automatic updater must never pull a public, keyless release over it. */
class UpdateChannelTest {

    @Test fun aBuildWithEitherKeyIsPersonal() {
        assertTrue(UpdateChannel.personal(cheaperKey = "ci_live_x", geminiKey = ""))
        assertTrue(UpdateChannel.personal(cheaperKey = "", geminiKey = "AIzaX"))
        assertTrue(UpdateChannel.personal("a", "b"))
    }

    @Test fun thePublicBuildCarriesNoKeys() {
        assertFalse(UpdateChannel.personal(cheaperKey = "", geminiKey = ""))
        assertFalse(UpdateChannel.personal(cheaperKey = "  ", geminiKey = "\n"))
    }

    @Test fun theCardSaysWhyAPersonalBuildIsNotOverwritten() {
        assertNull(UpdateChannel.personalNote(korean = true, personal = false))
        assertNull(UpdateChannel.personalNote(korean = false, personal = false))
        val ko = UpdateChannel.personalNote(korean = true, personal = true)!!
        assertTrue(ko, ko.contains("자동"))
        val en = UpdateChannel.personalNote(korean = false, personal = true)!!
        assertTrue(en, en.contains("public"))
    }
}
