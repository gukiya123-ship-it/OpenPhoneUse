package com.phoneuse.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * A personal build's own update channel: one small JSON the owner keeps beside the APK (a Drive folder, a gist, a
 * static page) with the newest build's [versionCode], [versionName] and a direct [downloadUrl]. The app asks that one
 * URL instead of the public GitHub releases, so an update never replaces a build that carries the owner's keys with a
 * public one that has none.
 *
 * The file is deliberately tiny and tolerant: unknown keys are ignored, a missing download link makes the entry
 * unusable, and anything unreadable reads as "no update" rather than a crash.
 */
object PersonalUpdates {
    data class Entry(
        val versionCode: Int,
        val versionName: String,
        val downloadUrl: String,
        val notes: String = "",
        val sha256: String? = null,
    )

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** The JSON's one entry, or null when it is not a usable update file. */
    fun parse(body: String): Entry? {
        val o = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
        val code = o["versionCode"]?.jsonPrimitive?.intOrNull ?: return null
        val name = o["versionName"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val url = o["downloadUrl"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (code <= 0 || name.isEmpty() || url.isEmpty()) return null
        if (!url.startsWith("https://")) return null
        return Entry(
            versionCode = code,
            versionName = name,
            downloadUrl = url,
            notes = o["notes"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            sha256 = o["sha256"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase()?.takeIf { it.length == 64 },
        )
    }

    /** The entry as an installable release when it is newer than [currentCode]; null when there is nothing to do. */
    fun newer(entry: Entry, currentCode: Long): AppRelease? {
        if (entry.versionCode.toLong() <= currentCode) return null
        val version = SemVer.parse(entry.versionName) ?: return null
        return AppRelease(
            tag = "v${entry.versionName.removePrefix("v")}",
            version = version,
            title = "v${entry.versionName.removePrefix("v")}",
            notes = entry.notes,
            pageUrl = null,
            apk = UpdateAsset("PhoneUse-v${entry.versionName.removePrefix("v")}-enhanced.apk", entry.downloadUrl, 0),
            sha256 = entry.sha256,
        )
    }

    /** The address this build was given, or "" for a public build (BuildConfig, else the packaged assets file). */
    fun url(
        configured: String = com.phoneuse.BuildConfig.PERSONAL_UPDATE_URL.ifBlank {
            com.phoneuse.app.PersonalSeed.get("personal.updateUrl")
        },
    ): String = configured.trim().takeIf { it.startsWith("https://") }.orEmpty()

    /**
     * v0.0.89: the settings card's answer from the owner's own latest.json. A newer entry is an Available release;
     * the same or an older one is UpToDate of the app's own [current] version (not the file's or the GitHub
     * release's number — that is what showed "최신 버전이에요 (v0.0.84)" on a v0.0.88 build); an unreadable file is
     * null so the GitHub check answers instead.
     */
    fun outcome(body: String, installedCode: Long, current: SemVer): UpdateChecker.Outcome? {
        val entry = parse(body) ?: return null
        val release = newer(entry, installedCode)
        if (release != null) return UpdateChecker.Outcome.Available(release)
        return UpdateChecker.Outcome.UpToDate(current)
    }

    /** The file's own name in the shared folder, so the owner knows what to replace. */
    const val FILE = "latest.json"
}
