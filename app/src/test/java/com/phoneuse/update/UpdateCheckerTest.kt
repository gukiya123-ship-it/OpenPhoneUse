package com.phoneuse.update

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class UpdateCheckerTest {

    private lateinit var server: MockWebServer
    private val current = SemVer.parse("0.0.27")!!

    @Before fun setUp() {
        server = MockWebServer().also { it.start() }
    }

    @After fun tearDown() {
        runCatching { server.shutdown() }
    }

    private fun checker() = UpdateChecker(
        http = OkHttpClient(),
        current = current,
        repo = UpdateChecker.REPO,
        apiBase = server.url("").toString().trimEnd('/'),
    )

    private fun json(body: String, code: Int = 200) = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private fun release(
        tag: String,
        apk: String? = "PhoneUse-$tag-public.apk",
        size: Long = 25_349_500,
        prerelease: Boolean = false,
    ): String {
        val assets = apk?.let {
            """[{"name":"$it","size":$size,"browser_download_url":"https://example.com/$it"}]"""
        } ?: "[]"
        return """
            {
              "tag_name": "$tag",
              "name": "폰유즈 $tag",
              "draft": false,
              "prerelease": $prerelease,
              "html_url": "https://github.com/example/releases/tag/$tag",
              "body": "새 버전이에요",
              "assets": $assets
            }
        """.trimIndent()
    }

    @Test fun aNewerReleaseWithAnApkNamingItsFile() = runBlocking {
        server.enqueue(json(release("v0.0.29")))
        val outcome = checker().check()
        val available = outcome as UpdateChecker.Outcome.Available
        assertEquals(SemVer(0, 0, 29), available.release.version)
        assertEquals("https://example.com/PhoneUse-v0.0.29-public.apk", available.release.apk?.url)
        assertEquals("/repos/${UpdateChecker.REPO}/releases/latest", server.takeRequest().path)
    }

    @Test fun theRequestSaysWhoItIs() = runBlocking {
        server.enqueue(json(release("v0.0.29")))
        checker().check()
        val request: RecordedRequest = server.takeRequest()
        assertEquals(UpdateChecker.USER_AGENT, request.getHeader("User-Agent"))
        assertEquals("application/vnd.github+json", request.getHeader("Accept"))
    }

    @Test fun theSameVersionIsUpToDate() = runBlocking {
        server.enqueue(json(release("v0.0.27")))
        val outcome = checker().check() as UpdateChecker.Outcome.UpToDate
        assertEquals(SemVer(0, 0, 27), outcome.latest)
    }

    @Test fun anOlderReleaseIsUpToDate() = runBlocking {
        server.enqueue(json(release("v0.0.26")))
        val outcome = checker().check() as UpdateChecker.Outcome.UpToDate
        assertEquals(SemVer(0, 0, 26), outcome.latest)
    }

    @Test fun aNewerReleaseWithNothingAttachedSaysSo() = runBlocking {
        server.enqueue(json(release("v0.0.29", apk = null)))
        val outcome = checker().check() as UpdateChecker.Outcome.NoApk
        assertEquals(SemVer(0, 0, 29), outcome.release.version)
    }

    @Test fun noLatestReleaseFallsBackToTheList() = runBlocking {
        server.enqueue(json("""{"message":"Not Found"}""", code = 404))
        server.enqueue(
            json(
                "[" + release("v0.0.28") + "," + release("v0.0.29") + "]",
            ),
        )
        val outcome = checker().check() as UpdateChecker.Outcome.Available
        assertEquals(SemVer(0, 0, 29), outcome.release.version)
        server.takeRequest() // /releases/latest
        assertEquals("/repos/${UpdateChecker.REPO}/releases?per_page=20", server.takeRequest().path)
    }

    @Test fun theListSkipsPreReleases() = runBlocking {
        server.enqueue(json("""{"message":"Not Found"}""", code = 404))
        server.enqueue(json("[" + release("v0.1.0", prerelease = true) + "," + release("v0.0.29") + "]"))
        val outcome = checker().check() as UpdateChecker.Outcome.Available
        assertEquals(SemVer(0, 0, 29), outcome.release.version)
    }

    @Test fun anEmptyListSaysThereAreNoReleases() = runBlocking {
        server.enqueue(json("""{"message":"Not Found"}""", code = 404))
        server.enqueue(json("[]"))
        assertEquals(UpdateChecker.Outcome.NoReleases, checker().check())
    }

    @Test fun aReleaseGitHubMarksAsAPreReleaseIsNotOffered() = runBlocking {
        // The tag says nothing about it; GitHub's own pre-release flag does.
        server.enqueue(json(release("v0.0.29", prerelease = true)))
        val outcome = checker().check() as UpdateChecker.Outcome.UpToDate
        assertEquals(SemVer(0, 0, 29), outcome.latest)
    }

    @Test fun aRateLimitIsItsOwnAnswer() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(403)
                .setHeader("X-RateLimit-Remaining", "0")
                .setBody("""{"message":"API rate limit exceeded for 1.2.3.4."}"""),
        )
        val outcome = checker().check() as UpdateChecker.Outcome.Failed
        assertEquals(UpdateChecker.Failure.RATE_LIMITED, outcome.reason)
        assertTrue(UpdateChecker.message(outcome).isNotEmpty())
    }

    @Test fun anotherRefusalIsAnHttpFailure() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("oops"))
        val outcome = checker().check() as UpdateChecker.Outcome.Failed
        assertEquals(UpdateChecker.Failure.HTTP, outcome.reason)
    }

    @Test fun anAnswerThatIsNotJsonIsABadAnswer() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("<html>hello</html>"))
        val outcome = checker().check() as UpdateChecker.Outcome.Failed
        assertEquals(UpdateChecker.Failure.BAD_JSON, outcome.reason)
    }

    @Test fun aNetworkErrorIsReportedNotThrown() = runBlocking {
        val checker = checker()
        server.shutdown()
        val outcome = checker.check() as UpdateChecker.Outcome.Failed
        assertEquals(UpdateChecker.Failure.NETWORK, outcome.reason)
    }

    @Test fun theDecisionItself() {
        val newer = AppRelease(
            tag = "v0.0.29", version = SemVer(0, 0, 29), title = "", notes = "", pageUrl = null,
            apk = UpdateAsset("PhoneUse-v0.0.29-public.apk", "https://example.com/a.apk", 1),
        )
        assertTrue(UpdateChecker.decide(current, newer) is UpdateChecker.Outcome.Available)
        assertTrue(UpdateChecker.decide(current, newer.copy(version = SemVer(0, 0, 27), tag = "v0.0.27")) is UpdateChecker.Outcome.UpToDate)
        assertTrue(UpdateChecker.decide(current, newer.copy(apk = null)) is UpdateChecker.Outcome.NoApk)
        // A pre-release is never offered over a release, whatever its number — by tag or by GitHub's own flag.
        assertTrue(UpdateChecker.decide(current, newer.copy(version = SemVer(0, 0, 30, "beta.1"))) is UpdateChecker.Outcome.UpToDate)
        assertTrue(UpdateChecker.decide(current, newer.copy(prerelease = true)) is UpdateChecker.Outcome.UpToDate)
    }
}
