package com.phoneuse.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Auto update: on by default, at most one check per [AutoUpdater.RECHECK_MS] (a resume asks again when the last one
 * found nothing or failed), a release that was actually offered is never downloaded twice in a session, and the
 * update itself is only ever offered for a newer release of this fork.
 */
class AutoUpdaterTest {

    @Test fun aFoundReleaseIsHandledOncePerSession() {
        val session = AutoUpdateSession()
        assertTrue(session.begin(auto = true, at = 1_000))
        // The check found 0.0.38: this session offers it once.
        assertTrue(session.claim("0.0.38", at = 1_000))
        assertFalse(session.claim("0.0.38", at = 1_000))
        assertEquals(setOf("0.0.38"), session.handledVersions())
        // A resume after the cooldown checks again, and the same tag stays untouched.
        assertTrue(session.begin(auto = true, at = 1_000 + AutoUpdater.RECHECK_MS))
        assertFalse(session.claim("0.0.38", at = 1_000 + AutoUpdater.RECHECK_MS))
    }

    @Test fun aCheckThatFoundNothingIsRetriedAfterTheCooldown() {
        val session = AutoUpdateSession()
        assertTrue(session.begin(auto = true, at = 10_000))
        assertFalse(session.settled(at = 10_000))
        // A resume a moment later is not worth a GitHub call.
        assertFalse(session.begin(auto = true, at = 10_000 + AutoUpdater.RECHECK_MS - 1))
        // Two minutes after the last check it is.
        assertTrue(session.begin(auto = true, at = 10_000 + AutoUpdater.RECHECK_MS))
        // Nothing was marked handled by checks that found nothing.
        assertTrue(session.handledVersions().isEmpty())
    }

    @Test fun theCooldownFollowsAReleaseThatWasOffered() {
        // v0.0.85: zero cooldown — a later resume asks again at once; the same release is still handled once.
        val session = AutoUpdateSession()
        assertEquals(0L, AutoUpdater.RECHECK_MS)
        assertTrue(session.begin(auto = true, at = 1_000))
        assertTrue(session.claim("0.0.38", at = 1_000))
        assertTrue(session.begin(auto = true, at = 61_000))
        assertFalse(session.claim("0.0.38", at = 61_000))
    }

    @Test fun theSettingOffMeansNoCheckAtAll() {
        val session = AutoUpdateSession()
        assertFalse(session.begin(auto = false, at = 1_000))
        // Nothing was marked as handled by a start that never ran.
        assertTrue(session.begin(auto = true, at = 1_000))
        assertTrue(session.handledVersions().isEmpty())
    }

    @Test fun resetForgetsWhatWasHandled() {
        val session = AutoUpdateSession()
        assertTrue(session.begin(auto = true, at = 1_000))
        assertTrue(session.claim("0.0.38", at = 1_000))
        session.reset()
        assertTrue(session.begin(auto = true, at = 1_000))
        assertTrue(session.claim("0.0.38", at = 1_000))
    }

    @Test fun dueNeedsTheSettingAndAnElapsedCooldown() {
        assertTrue(AutoUpdater.due(auto = true, lastCheckAt = 0, now = 1_000))
        assertFalse(AutoUpdater.due(auto = true, lastCheckAt = 1_000, now = 1_000 + AutoUpdater.RECHECK_MS - 1))
        assertTrue(AutoUpdater.due(auto = true, lastCheckAt = 1_000, now = 1_000 + AutoUpdater.RECHECK_MS))
        assertFalse(AutoUpdater.due(auto = false, lastCheckAt = 0, now = 1_000))
    }

    /** v0.0.85: "앱 열기만 해도 자동업뎃" — a build is offered on every app open (no 12-hour quiet period). */
    @Test fun anOfferedBuildIsOfferedAgainOnTheNextOpen() {
        val now = 1_700_000_000_000L
        assertEquals(0L, AutoUpdater.OFFER_COOLDOWN_MS)
        assertTrue(AutoUpdater.shouldOffer("0.0.46", null, 0L, now))
        assertTrue(AutoUpdater.shouldOffer("0.0.46", "", 0L, now))
        // The same build is offered again at the next open (a cancelled install screen does not hide it).
        assertTrue(AutoUpdater.shouldOffer("0.0.46", "0.0.46", now, now + 60_000))
        assertTrue(AutoUpdater.shouldOffer("0.0.47", "0.0.46", now, now + 1_000))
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
