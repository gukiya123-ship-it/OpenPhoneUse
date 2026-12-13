package com.phoneuse.ui.theme

import com.phoneuse.ui.DaisyTabs
import com.phoneuse.ui.MainTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The rename: the launcher label and the app's own voice say Daisy, while the package, the accessibility service
 * and every saved setting keep the names they had (those are not text, and changing them would break the app's
 * own identity on the phone).
 */
class DaisyBrandTest {

    @Test fun theLauncherNameIsDaisyInBothLanguages() {
        assertEquals("Daisy", appName("values/strings.xml"))
        assertEquals("데이지", appName("values-ko/strings.xml"))
    }

    @Test fun theOldNameIsGoneFromTheLauncherLabel() {
        for (file in listOf("values/strings.xml", "values-ko/strings.xml")) {
            val name = appName(file)
            assertFalse("$file still shows the old name: $name", name.contains("OpenPhoneUse"))
            assertFalse("$file still shows the old name: $name", name.contains("폰유즈"))
        }
    }

    @Test fun theAccessibilityDescriptionIntroducesDaisy() {
        val en = resource("values/strings.xml")
        val ko = resource("values-ko/strings.xml")
        // What Settings shows for the service: Daisy by name, as the assistive tool Play review looks for, reading
        // only what the user asked and switchable off right there.
        assertTrue(en.contains("Daisy is an assistive"))
        assertTrue(ko.contains("데이지는") && ko.contains("보조 도구"))
        assertTrue(en.contains("turned off here"))
        assertTrue(ko.contains("언제든 끌 수 있어요"))
        assertFalse(en.contains("PhoneUse is an assistive"))
        assertFalse(ko.contains("폰유즈는 음성"))
    }

    @Test fun theAppIntroducesItselfInItsOwnVoice() {
        // Tests run in Korean.
        assertEquals("데이지", DaisyBrand.name())
        assertTrue(DaisyBrand.greeting().contains("데이지"))
        assertTrue(DaisyBrand.homeLine().contains("폰"))
        assertTrue(DaisyBrand.tagline().contains("폰"))
        assertEquals(DaisyBrand.name(), DaisyBrand.drawerTitle())
        assertEquals(DaisyBrand.tagline(), DaisyBrand.drawerSubtitle())
        for (line in listOf(
            DaisyBrand.name(), DaisyBrand.tagline(), DaisyBrand.greeting(), DaisyBrand.homeLine(),
            DaisyBrand.drawerTitle(), DaisyBrand.drawerSubtitle(), DaisyBrand.exploreTitle(),
            DaisyBrand.exploreSubtitle(), DaisyBrand.mineTitle(),
        )) {
            assertFalse(line, line.contains("OpenPhoneUse"))
            assertFalse(line, line.contains("폰유즈"))
        }
    }

    @Test fun theHubAndTheTabAreNamedAfterTheSameDaisy() {
        // The bar says 마이 and the hub's own title is the same word: one place, one name.
        assertEquals(DaisyBrand.mineTitle(), DaisyTabs.label(MainTab.MINE))
        assertTrue(DaisyTabs.label(MainTab.MINE).isNotBlank())
    }

    /** The app's own package keeps its identity: the rename is a label, not a new application. */
    @Test fun thePackageIsUntouched() {
        val gradle = file("build.gradle.kts").readText()
        assertTrue(gradle.contains("applicationId = \"com.phoneuse.kr\""))
        assertTrue(gradle.contains("namespace = \"com.phoneuse\""))
    }

    private fun appName(path: String): String {
        val text = resource(path)
        val match = Regex("""<string name="app_name"[^>]*>([^<]*)</string>""").find(text)
        assertTrue("app_name missing in $path", match != null)
        return match!!.groupValues[1]
    }

    private fun resource(path: String): String = file("src/main/res/$path").readText()

    private fun file(relative: String): File =
        listOf(File(relative), File("app/$relative")).firstOrNull { it.isFile }
            ?: error("not found: $relative (from ${File(".").absolutePath})")
}
