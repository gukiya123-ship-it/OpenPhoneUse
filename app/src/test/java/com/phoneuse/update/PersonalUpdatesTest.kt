package com.phoneuse.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The personal channel's tiny JSON: readable, usable, and quiet when it is neither. */
class PersonalUpdatesTest {

    private val body = """
        {"versionCode":54,"versionName":"0.0.54","downloadUrl":"https://drive.example/file/abc",
         "notes":"보관함·통화 개편","sha256":"${"a".repeat(64)}"}
    """.trimIndent()

    @Test fun aWholeFileReads() {
        val e = PersonalUpdates.parse(body)!!
        assertEquals(54, e.versionCode)
        assertEquals("0.0.54", e.versionName)
        assertEquals("https://drive.example/file/abc", e.downloadUrl)
        assertEquals("보관함·통화 개편", e.notes)
        assertNotNull(e.sha256)
    }

    @Test fun aNewerCodeBecomesAnInstallableRelease() {
        val e = PersonalUpdates.parse(body)!!
        val release = PersonalUpdates.newer(e, currentCode = 53)!!
        assertEquals("v0.0.54", release.tag)
        assertEquals("https://drive.example/file/abc", release.apk!!.url)
        // The same build or an older one is nothing to do.
        assertNull(PersonalUpdates.newer(e, currentCode = 54))
        assertNull(PersonalUpdates.newer(e, currentCode = 60))
    }

    @Test fun aBrokenFileReadsAsNothing() {
        assertNull(PersonalUpdates.parse("not json"))
        assertNull(PersonalUpdates.parse("""{"versionCode":54}"""))
        // A download link that is not https is refused, so the check can never fetch over plain http.
        assertNull(PersonalUpdates.parse("""{"versionCode":54,"versionName":"0.0.54","downloadUrl":"http://x/y"}"""))
        assertNull(PersonalUpdates.parse("""{"versionCode":0,"versionName":"0.0.54","downloadUrl":"https://x/y"}"""))
    }

    @Test fun anEmptyAddressMeansThePublicBuild() {
        assertEquals("", PersonalUpdates.url(""))
        assertEquals("", PersonalUpdates.url("  "))
        assertEquals("", PersonalUpdates.url("http://x"))
        assertEquals("https://x/latest.json", PersonalUpdates.url(" https://x/latest.json "))
    }

    @Test fun unknownKeysAreIgnoredAndNotesMayBeMissing() {
        val e = PersonalUpdates.parse("""{"versionCode":7,"versionName":"0.0.7","downloadUrl":"https://a/b","extra":1}""")!!
        assertEquals("", e.notes)
        assertNull(e.sha256)
        assertTrue(PersonalUpdates.newer(e, 1) != null)
    }
}
