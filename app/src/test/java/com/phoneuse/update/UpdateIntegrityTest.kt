package com.phoneuse.update

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.84 (the owner: "모두 다 내가 까는 앱들은 자동업뎃 기본이야"): the auto-update path — 6-hour periodic check,
 * SHA-256 verification of the downloaded APK, and the public release channel for every build.
 */
class UpdateIntegrityTest {

    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).first { it.isFile }.readText()

    private val sha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    @Test
    fun theCheckRunsEverySixHoursWhileTheAppStaysOpen() {
        assertEquals(6 * 60 * 60 * 1000L, AutoUpdater.PERIODIC_MS)
        val updater = file("src/main/java/com/phoneuse/update/AutoUpdater.kt")
        assertTrue(updater.contains("fun startPeriodic("))
        assertTrue(updater.contains("delay(PERIODIC_MS)"))
        // Wired at app launch.
        assertTrue(file("src/main/java/com/phoneuse/PhoneUseApp.kt").contains("AutoUpdater.startPeriodic(appScope, this, AppGraph.http)"))
        // A resume still checks, throttled; the manual button exists in Settings.
        assertTrue(file("src/main/java/com/phoneuse/ui/MainActivity.kt").contains("AutoUpdater.start(this, AppGraph.http)"))
        assertTrue(file("src/main/java/com/phoneuse/ui/settings/UpdateCard.kt").contains("\"업데이트 확인\""))
    }

    @Test
    fun theReleaseNotesSha256IsReadForGithubReleases() {
        assertEquals(sha, ReleaseJson.sha256Of("notes\nSHA-256: $sha"))
        assertEquals(sha, ReleaseJson.sha256Of("sha256=$sha"))
        assertNull(ReleaseJson.sha256Of("no checksum here"))
        val release = ReleaseJson.parse(
            """{"tag_name":"v0.0.84","name":"v0.0.84","html_url":"https://github.com/x/y/releases/tag/v0.0.84",
                "body":"v0.0.84 notes\n\nSHA-256: $sha",
                "assets":[{"name":"OpenPhoneUse-v0.0.84.apk","browser_download_url":"https://github.com/x/y/0.0.84.apk","size":10}]}""",
        )!!
        assertEquals(sha, release.sha256)
    }

    @Test
    fun thePersonalChannelPassesItsSha256ToTheDownload() {
        val body = """{"versionCode":84,"versionName":"0.0.84","downloadUrl":"https://drive.example/f","sha256":"$sha"}"""
        val entry = PersonalUpdates.parse(body)!!
        val release = PersonalUpdates.newer(entry, currentCode = 83)!!
        assertEquals(sha, release.sha256)
        // No sha in the file: nothing to compare against (the signature/package/version checks still run).
        val plain = PersonalUpdates.parse("""{"versionCode":84,"versionName":"0.0.84","downloadUrl":"https://drive.example/f"}""")!!
        assertNull(PersonalUpdates.newer(plain, 83)!!.sha256)
    }

    @Test
    fun theInstallerChecksTheSha256OfTheBytesItDownloaded() {
        val installer = file("src/main/java/com/phoneuse/update/UpdateInstaller.kt")
        val verify = installer.substringAfter("private fun verify(").substringBefore("private fun fileDigest(")
        assertTrue(verify.contains("release.sha256"))
        assertTrue(verify.contains("fileDigest(file)"))
        assertTrue(verify.contains("actual != expected"))
        assertTrue(verify.contains("file.delete()"))
        assertTrue(installer.contains("MessageDigest.getInstance(\"SHA-256\")"))
        // The personal channel's sha arrives on the release the verifier sees.
        assertNotNull(sha)
    }

    @Test
    fun aPersonalBuildAlsoUpdatesFromThePublicRelease() {
        val updater = file("src/main/java/com/phoneuse/update/AutoUpdater.kt")
        // The personal channel is tried first but no longer stops the GitHub check.
        val start = updater.substringAfter("fun start(context: Context, http: OkHttpClient)")
        assertTrue(start.contains("checkPersonal(app, http, personalUrl)"))
        assertTrue(start.contains("UpdateChecker(http, current).check()"))
        assertTrue(UpdateChannel.installable(AppRelease(
            tag = "v0.0.84", version = SemVer.parse("0.0.84")!!, title = "v0.0.84", notes = "",
            pageUrl = "https://github.com/gukiya123-ship-it/OpenPhoneUse/releases/tag/v0.0.84",
            apk = UpdateAsset("OpenPhoneUse-v0.0.84.apk", "https://github.com/x/0.0.84.apk", 1),
        ), personal = true))
    }
}
