package com.phoneuse.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LicensesTest {
    private val sample = """
        {"libraries":[
          {"uniqueId":"com.squareup.okhttp3:okhttp","artifactVersion":"4.12.0","name":"OkHttp",
           "developers":[{"name":"Square, Inc."}],"organization":{"name":"Square"},"licenses":["Apache-2.0"],"funding":[]},
          {"uniqueId":"androidx.compose:compose-bom","artifactVersion":"2026.06.01","name":"Jetpack Compose Libraries BOM",
           "developers":[],"licenses":["Apache-2.0"]},
          {"uniqueId":"com.google.android.gms:play-services-base","artifactVersion":"18.5.0","name":"",
           "developers":[],"licenses":["ASDKL"]},
          {"uniqueId":"org.osmdroid:osmdroid-android","artifactVersion":"6.1.20","name":"osmdroid",
           "developers":[],"organization":{"name":"osmdroid"},"licenses":["Apache-2.0"],"somethingNew":1},
          {"uniqueId":"org.jetbrains.kotlinx:kotlinx-coroutines-core","artifactVersion":"1.11.0","name":"kotlinx-coroutines-core",
           "developers":[],"licenses":["Apache-2.0"]},
          {"uniqueId":"com.anthropic:anthropic-java","artifactVersion":"3.8.0","name":"Anthropic Java SDK",
           "developers":[],"licenses":["MIT"]},
          {"uniqueId":"com.google.guava:listenablefuture","artifactVersion":"1.0","name":"listenablefuture",
           "developers":[],"licenses":["Apache-2.0"]}
        ],
        "licenses":{
          "Apache-2.0":{"name":"Apache License 2.0","url":"https://spdx.org/licenses/Apache-2.0.html","content":"  Apache text\n","hash":"x"},
          "ASDKL":{"name":"Android Software Development Kit License","url":"https://developer.android.com/studio/terms.html"},
          "MIT":{"name":"MIT License","url":"https://spdx.org/licenses/MIT.html","content":"MIT text"}
        }}
    """.trimIndent()

    @Test
    fun `libraries are sorted by name and fall back to the artifact id`() {
        val notices = Licenses.parse(sample)
        assertTrue(
            notices.libraries.map { it.name }.containsAll(
                listOf("Jetpack Compose Libraries BOM", "OkHttp", "osmdroid", "play-services-base"),
            ),
        )
        // Within its section each group is sorted by name too.
        val android = notices.sections.first { it.category == LicenseCategory.ANDROID }
        assertEquals(listOf("Jetpack Compose Libraries BOM"), android.libraries.map { it.name })
        assertTrue(notices.sections.all { section -> section.libraries.map { it.name } == section.libraries.map { it.name }.sortedBy { it.lowercase() } })
    }

    @Test
    fun `author is the first developer, else the organization, else empty`() {
        val byName = Licenses.parse(sample).libraries.associateBy { it.name }
        assertEquals("Square, Inc.", byName.getValue("OkHttp").author)
        assertEquals("osmdroid", byName.getValue("osmdroid").author)
        assertEquals("", byName.getValue("Jetpack Compose Libraries BOM").author)
        assertEquals("18.5.0", byName.getValue("play-services-base").version)
    }

    @Test
    fun `only licences a library uses are kept, with their text trimmed`() {
        val texts = Licenses.parse(sample).texts
        assertEquals(
            listOf("Android Software Development Kit License", "Apache License 2.0", "MIT License"),
            texts.map { it.name },
        )
        assertEquals("Apache text", texts.first { it.id == "Apache-2.0" }.text)
        assertTrue(texts.first { it.id == "ASDKL" }.text.isEmpty())
        assertEquals("https://developer.android.com/studio/terms.html", texts.first { it.id == "ASDKL" }.url)
    }

    @Test
    fun `an empty list parses to nothing`() {
        val notices = Licenses.parse("""{"libraries":[],"licenses":{}}""")
        assertTrue(notices.libraries.isEmpty() && notices.texts.isEmpty() && notices.sections.isEmpty())
    }

    @Test
    fun `every library lands in the section its maven group belongs to`() {
        assertEquals(LicenseCategory.ANDROID, Licenses.categoryOf("androidx.core:core-ktx"))
        assertEquals(LicenseCategory.KOTLIN, Licenses.categoryOf("org.jetbrains.kotlinx:kotlinx-coroutines-android"))
        assertEquals(LicenseCategory.KOTLIN, Licenses.categoryOf("org.jetbrains:annotations"))
        assertEquals(LicenseCategory.GOOGLE_PLAY, Licenses.categoryOf("com.google.android.gms:play-services-location"))
        assertEquals(LicenseCategory.MAP, Licenses.categoryOf("org.osmdroid:osmdroid-android"))
        assertEquals(LicenseCategory.AI_NETWORK, Licenses.categoryOf("com.anthropic:anthropic-java"))
        assertEquals(LicenseCategory.AI_NETWORK, Licenses.categoryOf("com.squareup.okhttp3:okhttp"))
        assertEquals(LicenseCategory.AI_NETWORK, Licenses.categoryOf("com.fasterxml.jackson.core:jackson-databind"))
        assertEquals(LicenseCategory.OTHER, Licenses.categoryOf("com.google.guava:listenablefuture"))
    }

    @Test
    fun `sections follow the fixed order, keep only what is there, and hold every library once`() {
        val notices = Licenses.parse(sample)
        assertEquals(
            listOf(
                LicenseCategory.ANDROID,
                LicenseCategory.KOTLIN,
                LicenseCategory.AI_NETWORK,
                LicenseCategory.GOOGLE_PLAY,
                LicenseCategory.MAP,
                LicenseCategory.OTHER,
            ),
            notices.sections.map { it.category },
        )
        // No empty group is shown, and nothing is dropped.
        assertTrue(notices.sections.all { it.libraries.isNotEmpty() })
        assertEquals(notices.libraries.toSet(), notices.sections.flatMap { it.libraries }.toSet())
    }

    @Test
    fun `a row reads name version and licence`() {
        val notices = Licenses.parse(sample)
        val okhttp = notices.libraries.first { it.name == "OkHttp" }
        assertEquals("4.12.0 • Apache-2.0", okhttp.meta { id -> id })
        assertEquals("Apache License 2.0", notices.licenseLabel(okhttp))
        // A library with no version and no licence still reads as its name alone.
        val bare = LicensedLibrary("org.x:y", "y", "", "", emptyList())
        assertEquals("", bare.meta { id -> id })
    }

    @Test
    fun `tapping a library opens its full text and back returns to the list`() {
        val notices = Licenses.parse(sample)
        val browser = LicenseBrowser(notices)
        assertFalse(browser.isOpen)
        assertNull(browser.opened)
        assertTrue(browser.detail().isEmpty())
        // Back at the list is not consumed: the page closes instead.
        assertFalse(browser.back())

        val okhttp = notices.libraries.first { it.name == "OkHttp" }
        browser.open(okhttp)
        assertTrue(browser.isOpen)
        assertEquals(okhttp, browser.opened)
        assertEquals(listOf("Apache License 2.0"), browser.detail().map { it.name })
        assertEquals("Apache text", browser.detail().first().text)

        // Back closes the detail, and only then is the list back.
        assertTrue(browser.back())
        assertFalse(browser.isOpen)
        assertFalse(browser.back())

        // A licence with no text still opens: the screen shows its address instead.
        val play = notices.libraries.first { it.name == "play-services-base" }
        browser.open(play)
        assertEquals(listOf("Android Software Development Kit License"), browser.detail().map { it.name })
        assertEquals("https://developer.android.com/studio/terms.html", browser.detail().first().url)
        assertTrue(browser.detail().first().text.isEmpty())
    }
}
