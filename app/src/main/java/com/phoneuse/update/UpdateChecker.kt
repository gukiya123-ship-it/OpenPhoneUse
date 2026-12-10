package com.phoneuse.update

import com.phoneuse.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Asks GitHub for this fork's newest release and says what to do about it.
 *
 * `GET /repos/{repo}/releases/latest` is the one call; a repository with no published release answers 404, and then
 * the release list is read instead (the newest non-draft, non-pre-release entry). Every answer becomes an [Outcome];
 * nothing here throws, so the button always has something to show — including that the check itself failed.
 */
class UpdateChecker(
    private val http: OkHttpClient,
    private val current: SemVer,
    private val repo: String = REPO,
    private val apiBase: String = GITHUB_API,
) {

    sealed interface Outcome {
        /** [release] is newer than the app and carries an APK. */
        data class Available(val release: AppRelease) : Outcome

        /** Nothing to install: the newest release is the app's own version or older. */
        data class UpToDate(val latest: SemVer) : Outcome

        /** A newer release exists but has no APK attached. */
        data class NoApk(val release: AppRelease) : Outcome

        /** The repository has no published release at all yet. */
        data object NoReleases : Outcome

        /** The check itself failed; [detail] is for the log, not the user. */
        data class Failed(val reason: Failure, val detail: String? = null) : Outcome
    }

    enum class Failure { NETWORK, RATE_LIMITED, HTTP, BAD_JSON }

    suspend fun check(): Outcome = withContext(Dispatchers.IO) {
        val latest = try {
            get("$apiBase/repos/$repo/releases/latest")
        } catch (e: IOException) {
            return@withContext Outcome.Failed(Failure.NETWORK, e.message)
        }
        when (latest.code) {
            200 -> ReleaseJson.parse(latest.body)?.let { decide(current, it) }
                ?: Outcome.Failed(Failure.BAD_JSON, latest.body.take(200))

            404 -> checkList()

            403 -> if (latest.rateLimited) Outcome.Failed(Failure.RATE_LIMITED, latest.body.take(200))
            else Outcome.Failed(Failure.HTTP, "HTTP 403 · ${latest.body.take(160)}")

            else -> Outcome.Failed(Failure.HTTP, "HTTP ${latest.code}")
        }
    }

    /** No `latest` release (404): the list still holds published ones, so the newest there answers the question. */
    private suspend fun checkList(): Outcome {
        val list = try {
            get("$apiBase/repos/$repo/releases?per_page=20")
        } catch (e: IOException) {
            return Outcome.Failed(Failure.NETWORK, e.message)
        }
        return when {
            list.code == 200 -> {
                val releases = ReleaseJson.parseList(list.body)
                if (releases.isEmpty()) Outcome.NoReleases else decide(current, releases.first())
            }
            list.code == 403 && list.rateLimited -> Outcome.Failed(Failure.RATE_LIMITED, list.body.take(200))
            else -> Outcome.Failed(Failure.HTTP, "HTTP ${list.code}")
        }
    }

    private class Answer(val code: Int, val body: String, val rateLimited: Boolean)

    private fun get(url: String): Answer {
        val request = Request.Builder()
            .url(url)
            // GitHub answers a request with no User-Agent with 403, and the JSON media type keeps the reply small.
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .build()
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            val remaining = response.header("X-RateLimit-Remaining")
            val exhausted = remaining == "0" || body.contains("rate limit", ignoreCase = true) && response.code == 403
            return Answer(response.code, body, exhausted)
        }
    }

    companion object {
        const val REPO = "gukiya123-ship-it/OpenPhoneUse"
        const val GITHUB_API = "https://api.github.com"
        const val USER_AGENT = "OpenPhoneUse-Android"

        /** The rule itself, kept apart from the network so it can be read (and tested) on its own. */
        fun decide(current: SemVer, release: AppRelease): Outcome = when {
            // A pre-release is never installed over a release, whatever its number says — neither a `-rc.1` tag nor a
            // release GitHub marks as a pre-release.
            release.prerelease || release.version.isPrerelease -> Outcome.UpToDate(release.version)
            !release.version.isNewerThan(current) -> Outcome.UpToDate(release.version)
            release.apk == null -> Outcome.NoApk(release)
            else -> Outcome.Available(release)
        }

        /** The one line the settings card shows for a failed check. */
        fun message(outcome: Outcome.Failed): String = when (outcome.reason) {
            Failure.NETWORK -> tr("Couldn't reach GitHub · check the connection", "GitHub에 연결하지 못했어요 · 인터넷을 확인해 주세요")
            Failure.RATE_LIMITED -> tr("GitHub is limiting requests · try again later", "GitHub 요청 한도에 걸렸어요 · 잠시 뒤 다시 확인해 주세요")
            Failure.HTTP -> tr("GitHub answered with an error", "GitHub가 오류로 답했어요")
            Failure.BAD_JSON -> tr("Couldn't read the release information", "릴리스 정보를 읽지 못했어요")
        }
    }
}
