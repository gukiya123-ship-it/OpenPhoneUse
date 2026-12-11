package com.phoneuse.ui.accessibility

import com.phoneuse.i18n.Lang
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityDisclosureTest {
    /** The prefs file, in memory. */
    private class FakeStore(var saved: Int = 0) : ConsentStore {
        override fun version(): Int = saved
        override fun write(version: Int) {
            saved = version
        }
    }

    /** Runs [block] in English (the tests otherwise run pinned to Korean). */
    private fun english(block: () -> Unit) {
        val was = Lang.korean
        Lang.korean = false
        try {
            block()
        } finally {
            Lang.korean = was
        }
    }

    @Test
    fun everyRequiredPointIsWritten() {
        val sections = AccessibilityDisclosure.sections()
        // All five policy points, once each, in a fixed order.
        assertEquals(AccessibilityDisclosure.Item.entries, sections.map { it.item })
        for (s in sections) {
            assertTrue("${s.item} title", s.title.isNotBlank())
            assertTrue("${s.item} body", s.body.isNotBlank())
        }
        assertTrue(AccessibilityDisclosure.missingItems().isEmpty())
        assertTrue(AccessibilityDisclosure.isComplete())
    }

    @Test
    fun disclosureNamesThePurposeDataScopeAndControls() {
        val ko = AccessibilityDisclosure.sections().joinToString("\n") { it.title + "\n" + it.body }
        // Assistive purpose, the data read, the sharing limit, and the safety controls.
        assertTrue(ko.contains("보조 도구"))
        assertTrue(ko.contains("화면"))
        assertTrue(ko.contains("캡처"))
        assertTrue(ko.contains("앱"))
        assertTrue(ko.contains("제3자"))
        assertTrue(ko.contains("결제"))
        assertTrue(ko.contains("녹음"))
        assertTrue(ko.contains("삭제"))
        assertTrue(ko.contains("중단"))
        assertTrue(ko.contains("사용 안 함"))

        english {
            val en = AccessibilityDisclosure.sections().joinToString("\n") { it.title + "\n" + it.body }
            assertTrue(en.contains("assistive"))
            assertTrue(en.contains("screen"))
            assertTrue(en.contains("screenshot"))
            assertTrue(en.contains("third parties"))
            assertTrue(en.contains("payment"))
            assertTrue(en.contains("calls"))
            assertTrue(en.contains("uninstalling"))
            assertTrue(en.contains("Stop"))
        }
    }

    @Test
    fun theAnswerIsTheWordingThePlayPolicyAsksFor() {
        assertEquals("동의하고 설정으로 이동", AccessibilityDisclosure.agreeLabel())
        assertEquals("취소", AccessibilityDisclosure.cancelLabel())
        english {
            assertEquals("Agree and continue", AccessibilityDisclosure.agreeLabel())
            assertEquals("Cancel", AccessibilityDisclosure.cancelLabel())
            assertEquals("Before you turn on accessibility", AccessibilityDisclosure.title())
        }
        assertEquals("접근성 서비스를 켜기 전에", AccessibilityDisclosure.title())
    }

    @Test
    fun theDisclosureFollowsTheAppLanguage() {
        val ko = AccessibilityDisclosure.intro()
        english { assertTrue(AccessibilityDisclosure.intro() != ko) }
        assertEquals(ko, AccessibilityDisclosure.intro())
    }

    @Test
    fun settingsAreReachedOnlyAfterAgreement() {
        assertEquals(AccessibilityStep.SHOW_DISCLOSURE, AccessibilityGate.step(agreed = false))
        assertEquals(AccessibilityStep.OPEN_SETTINGS, AccessibilityGate.step(agreed = true))
        // Agreement is per version of the text: an older answer shows the notice again.
        assertEquals(AccessibilityStep.SHOW_DISCLOSURE, AccessibilityGate.step(agreedVersion = 0))
        assertEquals(AccessibilityStep.OPEN_SETTINGS, AccessibilityGate.step(agreedVersion = AccessibilityDisclosure.VERSION))
        assertEquals(
            AccessibilityStep.SHOW_DISCLOSURE,
            AccessibilityGate.step(agreedVersion = AccessibilityDisclosure.VERSION - 1),
        )
        assertEquals(
            AccessibilityStep.OPEN_SETTINGS,
            AccessibilityGate.step(agreedVersion = AccessibilityDisclosure.VERSION + 1),
        )
    }

    @Test
    fun agreementIsRememberedAndCanBeForgotten() {
        val store = FakeStore()
        assertFalse(AccessibilityConsent.agreed(store))

        assertEquals(AccessibilityDisclosure.VERSION, AccessibilityConsent.agree(store))
        assertTrue(AccessibilityConsent.agreed(store))
        // A second agreement keeps the same answer.
        AccessibilityConsent.agree(store)
        assertEquals(AccessibilityDisclosure.VERSION, store.version())

        AccessibilityConsent.forget(store)
        assertFalse(AccessibilityConsent.agreed(store))
        assertEquals(AccessibilityStep.SHOW_DISCLOSURE, AccessibilityGate.step(store.version()))
    }
}
