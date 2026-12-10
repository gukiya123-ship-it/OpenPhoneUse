package com.phoneuse.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SemVerTest {

    @Test fun readsTheTagsTheReleasesUse() {
        assertEquals(SemVer(0, 0, 29), SemVer.parse("v0.0.29"))
        assertEquals(SemVer(0, 0, 29), SemVer.parse("0.0.29"))
        assertEquals(SemVer(0, 0, 27), SemVer.parse("  0.0.27 "))
        assertEquals("0.0.29", SemVer.parse("v0.0.29").toString())
    }

    @Test fun aMissingPartCountsAsZero() {
        assertEquals(SemVer(1, 2), SemVer.parse("1.2"))
        assertEquals(SemVer(1, 2, 0), SemVer.parse("1.2.0"))
        assertEquals(0, SemVer.parse("1.2")!!.compareTo(SemVer.parse("1.2.0")!!))
    }

    @Test fun readsAPreRelease() {
        val beta = SemVer.parse("v1.0.0-beta.2")
        assertEquals(SemVer(1, 0, 0, "beta.2"), beta)
        assertTrue(beta!!.isPrerelease)
        assertFalse(SemVer.parse("1.0.0")!!.isPrerelease)
    }

    @Test fun whatIsNotAVersionStaysNull() {
        assertNull(SemVer.parse(null))
        assertNull(SemVer.parse(""))
        assertNull(SemVer.parse("v"))
        assertNull(SemVer.parse("latest"))
        assertNull(SemVer.parse("1.2.3.4"))
        // A bare major is not a version; the app's versionName and the tags are `major.minor.patch`.
        assertNull(SemVer.parse("2"))
        // An asset file name is not a version, and a date is not one either.
        assertNull(SemVer.parse("PhoneUse-v0.0.29-public.apk"))
        assertNull(SemVer.parse("2026-12-10"))
    }

    @Test fun theBiggerNumberIsNewer() {
        assertTrue(SemVer.parse("0.0.29")!!.isNewerThan(SemVer.parse("0.0.27")!!))
        assertTrue(SemVer.parse("0.1.0")!!.isNewerThan(SemVer.parse("0.0.99")!!))
        assertTrue(SemVer.parse("1.0.0")!!.isNewerThan(SemVer.parse("0.99.99")!!))
        assertTrue(SemVer.parse("0.0.28")!!.isNewerThan(SemVer.parse("0.0.27")!!))
    }

    @Test fun theSameOrAnOlderVersionIsNotNewer() {
        assertFalse(SemVer.parse("0.0.27")!!.isNewerThan(SemVer.parse("0.0.27")!!))
        assertFalse(SemVer.parse("0.0.26")!!.isNewerThan(SemVer.parse("0.0.27")!!))
        // Compared by number, not by text: "0.0.9" would sort above "0.0.29" as a string.
        assertFalse(SemVer.parse("0.0.9")!!.isNewerThan(SemVer.parse("0.0.29")!!))
    }

    @Test fun aPreReleaseComesBeforeItsRelease() {
        val beta1 = SemVer.parse("1.0.0-beta.1")!!
        val beta2 = SemVer.parse("1.0.0-beta.2")!!
        val release = SemVer.parse("1.0.0")!!
        assertTrue(beta2.isNewerThan(beta1))
        assertTrue(release.isNewerThan(beta2))
        assertFalse(beta2.isNewerThan(release))
        // A number below a word, as SemVer says: 1.0.0-2 comes before 1.0.0-beta.
        assertTrue(SemVer.parse("1.0.0-beta")!!.isNewerThan(SemVer.parse("1.0.0-2")!!))
        assertTrue(SemVer.parse("1.0.0-beta.1")!!.isNewerThan(SemVer.parse("1.0.0-beta")!!))
    }
}
