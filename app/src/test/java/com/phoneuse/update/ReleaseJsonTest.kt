package com.phoneuse.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseJsonTest {

    /** The shape `GET /releases/latest` answered for v0.0.29, cut to the fields the app reads. */
    private val latest = """
        {
          "url": "https://api.github.com/repos/gukiya123-ship-it/OpenPhoneUse/releases/1",
          "tag_name": "v0.0.29",
          "name": "폰유즈 v0.0.29 — 아쿠아 UI · 부드러운 넘김",
          "draft": false,
          "prerelease": false,
          "html_url": "https://github.com/gukiya123-ship-it/OpenPhoneUse/releases/tag/v0.0.29",
          "body": "폰유즈 0.0.29 — 아쿠아 UI\n\n## UI\n- **화면 가장자리 불빛이 아쿠아색이 됐어요.**\n- 스크롤·스와이프가 부드럽게 넘어가요.\n\n## 설치\n- 기존 v0.0.23~v0.0.28 위에 덮어쓰기로 설치돼요(같은 서명키, versionCode 29).\n",
          "assets": [
            {
              "name": "PhoneUse-v0.0.29-public.apk",
              "content_type": "application/vnd.android.package-archive",
              "size": 25349500,
              "browser_download_url": "https://github.com/gukiya123-ship-it/OpenPhoneUse/releases/download/v0.0.29/PhoneUse-v0.0.29-public.apk"
            }
          ]
        }
    """.trimIndent()

    @Test fun readsTheReleaseTheAppInstalls() {
        val release = ReleaseJson.parse(latest)!!
        assertEquals("v0.0.29", release.tag)
        assertEquals(SemVer(0, 0, 29), release.version)
        assertEquals("폰유즈 v0.0.29 — 아쿠아 UI · 부드러운 넘김", release.title)
        assertEquals("https://github.com/gukiya123-ship-it/OpenPhoneUse/releases/download/v0.0.29/PhoneUse-v0.0.29-public.apk", release.apk?.url)
        assertEquals(25_349_500L, release.apk?.size)
        assertTrue(release.notes.contains("아쿠아"))
        assertEquals("https://github.com/gukiya123-ship-it/OpenPhoneUse/releases/tag/v0.0.29", release.pageUrl)
    }

    @Test fun aTagThatIsNotAVersionIsNotARelease() {
        assertNull(ReleaseJson.parse("""{"tag_name":"nightly","assets":[]}"""))
        assertNull(ReleaseJson.parse("""{"name":"no tag"}"""))
    }

    @Test fun whatIsNotJsonIsNotARelease() {
        assertNull(ReleaseJson.parse(""))
        assertNull(ReleaseJson.parse("<html>403</html>"))
    }

    @Test fun aReleaseWithoutAssetsStillParses() {
        val release = ReleaseJson.parse("""{"tag_name":"v0.0.30","body":"","assets":[]}""")!!
        assertEquals(SemVer(0, 0, 30), release.version)
        assertNull(release.apk)
        // No name from the API: the tag stands in for it.
        assertEquals("v0.0.30", release.title)
    }

    @Test fun theApkIsPickedOutOfWhateverElseIsAttached() {
        val assets = listOf(
            UpdateAsset("PhoneUse-v0.0.29-public.apk.sha256", "https://example.com/a.sha256", 64),
            UpdateAsset("OpenPhoneUse-source.zip", "https://example.com/src.zip", 1000),
            UpdateAsset("README.txt", "https://example.com/readme", 10),
        )
        assertNull(ReleaseJson.pickApk(assets))
        assertNull(ReleaseJson.pickApk(emptyList()))
    }

    @Test fun thePlainNameWins() {
        val assets = listOf(
            UpdateAsset("PhoneUse-v0.0.29-public.apk", "https://example.com/public.apk", 25_000_000),
            UpdateAsset("OpenPhoneUse.apk", "https://example.com/openphoneuse.apk", 24_000_000),
        )
        assertEquals("OpenPhoneUse.apk", ReleaseJson.pickApk(assets)?.name)
    }

    @Test fun thisForksPublicBuildIsNext() {
        val assets = listOf(
            UpdateAsset("OpenPhoneUse-upstream.apk", "https://example.com/upstream.apk", 30_000_000),
            UpdateAsset("PhoneUse-v0.0.29-public.apk", "https://example.com/public.apk", 25_000_000),
        )
        assertEquals("PhoneUse-v0.0.29-public.apk", ReleaseJson.pickApk(assets)?.name)
    }

    @Test fun otherwiseTheLargestApkIsTaken() {
        val assets = listOf(
            UpdateAsset("OpenPhoneUse-small.apk", "https://example.com/small.apk", 1_000),
            UpdateAsset("OpenPhoneUse-big.APK", "https://example.com/big.apk", 9_000),
        )
        assertEquals("OpenPhoneUse-big.APK", ReleaseJson.pickApk(assets)?.name)
    }

    @Test fun anAssetWithNoUrlIsNotDownloadable() {
        val assets = listOf(UpdateAsset("OpenPhoneUse.apk", "", 9_000))
        assertNull(ReleaseJson.pickApk(assets.filter { it.url.isNotEmpty() }))
    }

    @Test fun theListLeavesOutDraftsAndPreReleases() {
        val list = """
            [
              {"tag_name":"v0.1.0","prerelease":true,"draft":false,"assets":[]},
              {"tag_name":"v0.0.29","prerelease":false,"draft":false,"assets":[]},
              {"tag_name":"v0.0.28","prerelease":false,"draft":false,"assets":[]}
            ]
        """.trimIndent()
        val releases = ReleaseJson.parseList(list)
        assertEquals(listOf(SemVer(0, 0, 29), SemVer(0, 0, 28)), releases.map { it.version })
    }

    @Test fun aDraftIsNotAReleaseYet() {
        assertNull(ReleaseJson.parse("""{"tag_name":"v0.0.30","draft":true,"assets":[]}"""))
        val list = ReleaseJson.parseList("""[{"tag_name":"v0.0.30","draft":true},{"tag_name":"v0.0.29"}]""")
        assertEquals(listOf(SemVer(0, 0, 29)), list.map { it.version })
    }

    @Test fun theNotesBecomeAFewLines() {
        val release = ReleaseJson.parse(latest)!!
        val summary = ReleaseNotes.summary(release.notes, maxChars = 400)
        assertTrue(summary.startsWith("· 화면 가장자리 불빛이 아쿠아색이 됐어요."))
        assertTrue(!summary.contains("##"))
        assertTrue(!summary.contains("**"))
        // The first line only repeated the version, which the card already shows.
        assertTrue(!summary.contains("폰유즈 0.0.29 — 아쿠아 UI"))
        // A heading does not leave a blank line behind it.
        assertTrue(!summary.contains("\n\n"))
    }

    @Test fun longNotesAreCutAtAWord() {
        val notes = "첫 줄\n" + "가나다라마바사 아자차카타파하 ".repeat(40)
        val summary = ReleaseNotes.summary(notes, maxChars = 100)
        assertTrue(summary.length <= 101)
        assertTrue(summary.endsWith("…"))
        assertTrue(!summary.contains("…" + " "))
    }

    @Test fun emptyNotesStayEmpty() {
        assertEquals("", ReleaseNotes.summary(""))
        assertEquals("", ReleaseNotes.summary("\n\n## \n", maxChars = 50))
    }

    @Test fun linksKeepTheirTextAndLoseTheirTarget() {
        val summary = ReleaseNotes.summary("자세히는 [릴리스 페이지](https://example.com)에서.")
        assertEquals("자세히는 릴리스 페이지에서.", summary)
    }
}
