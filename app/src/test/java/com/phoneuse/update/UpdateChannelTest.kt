package com.phoneuse.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.84 (the owner: "모두 다 내가 까는 앱들은 자동업뎃 기본이야"): every build, personal included, updates from
 * the public GitHub release — the fixed fork signing key and package keep the keys saved in the app's settings. The
 * key-carrying APK itself still never goes on a public link.
 */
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

    @Test fun everyBuildInstallsThePublicReleaseAndThePersonalChannel() {
        val public = AppRelease(
            tag = "v0.0.55",
            version = SemVer.parse("0.0.55")!!,
            title = "v0.0.55",
            notes = "",
            pageUrl = "https://github.com/example/releases/tag/v0.0.55",
            apk = UpdateAsset("app.apk", "https://example.com/app.apk", 1),
        )
        val personal = public.copy(pageUrl = null)
        // v0.0.84: a personal build also installs the public release — saved keys live in settings, not in the APK.
        assertTrue(UpdateChannel.installable(public, personal = true))
        assertTrue(UpdateChannel.installable(personal, personal = true))
        assertTrue(UpdateChannel.installable(public, personal = false))
        assertTrue(UpdateChannel.installable(personal, personal = false))
    }

    @Test fun theCardSaysTheKeysSurviveAnUpdate() {
        assertNull(UpdateChannel.personalNote(korean = true, personal = false))
        assertNull(UpdateChannel.personalNote(korean = false, personal = false))
        val ko = UpdateChannel.personalNote(korean = true, personal = true)!!
        assertTrue(ko, ko.contains("유지"))
        val en = UpdateChannel.personalNote(korean = false, personal = true)!!
        assertTrue(en, en.contains("keys"))
    }
}
