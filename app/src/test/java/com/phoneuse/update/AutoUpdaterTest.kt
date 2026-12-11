package com.phoneuse.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Auto update: on by default, one check per app version per session (a resume or a second start never downloads the
 * same build twice), and the update itself only ever offered for a newer release of this fork.
 */
class AutoUpdaterTest {

    @Test fun aSessionHandlesEachVersionOnce() {
        val session = AutoUpdateSession()
        assertTrue(session.begin(auto = true, version = "0.0.36"))
        assertFalse(session.begin(auto = true, version = "0.0.36"))
        // A build installed meanwhile is a new version: the next start checks again.
        assertTrue(session.begin(auto = true, version = "0.0.37"))
    }

    @Test fun theSettingOffMeansNoCheckAtAll() {
        val session = AutoUpdateSession()
        assertFalse(session.begin(auto = false, version = "0.0.36"))
        // Nothing was marked as handled by a start that never ran.
        assertTrue(session.begin(auto = true, version = "0.0.36"))
    }

    @Test fun resetForgetsWhatWasHandled() {
        val session = AutoUpdateSession()
        assertTrue(session.begin(auto = true, version = "0.0.36"))
        session.reset()
        assertTrue(session.begin(auto = true, version = "0.0.36"))
    }

    @Test fun dueNeedsBothTheSettingAndAnUnhandledVersion() {
        assertTrue(AutoUpdater.due(auto = true, version = "0.0.36", handled = emptySet()))
        assertFalse(AutoUpdater.due(auto = true, version = "0.0.36", handled = setOf("0.0.36")))
        assertFalse(AutoUpdater.due(auto = false, version = "0.0.36", handled = emptySet()))
    }

    /** The default a fresh install starts with (Settings \"자동 업데이트\"): automatic update is on. */
    @Test fun automaticUpdateIsOnByDefault() {
        assertTrue(com.phoneuse.app.SettingsStore.DEFAULT_AUTO_UPDATE)
    }

    /** The button-less flow ends at the newest release of this fork, and a newer one is what it offers. */
    @Test fun onlyANewerReleaseIsOffered() {
        val apk = UpdateAsset("PhoneUse-v0.0.36-public.apk", "https://example.com/a.apk", 24_000_000)
        val newer = AppRelease("v0.0.36", SemVer(0, 0, 36), "0.0.36", "", null, apk)
        val older = AppRelease("v0.0.35", SemVer(0, 0, 35), "0.0.35", "", null, apk)
        assertTrue(UpdateChecker.decide(SemVer(0, 0, 35), newer) is UpdateChecker.Outcome.Available)
        assertTrue(UpdateChecker.decide(SemVer(0, 0, 36), older) is UpdateChecker.Outcome.UpToDate)
        assertTrue(UpdateChecker.decide(SemVer(0, 0, 36), newer) is UpdateChecker.Outcome.UpToDate)
    }

    @Test fun theDownloadedShareIsReadFromTheBytesSoFar() {
        assertEquals(0, UpdateText.percent(0, 0))
        assertEquals(50, UpdateText.percent(12, 24))
        assertEquals(100, UpdateText.percent(30, 24))
    }
}
