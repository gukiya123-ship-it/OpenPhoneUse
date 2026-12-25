package com.phoneuse.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/** One file attached to a release. */
data class UpdateAsset(val name: String, val url: String, val size: Long)

/**
 * What the app needs from a GitHub release: its version, its notes and the APK to download.
 *
 * [apk] is null when the release carries no installable file (the app then says so instead of offering a download);
 * [version] is null only in [AppRelease.Unparsed] — see [ReleaseJson].
 */
data class AppRelease(
    val tag: String,
    val version: SemVer,
    val title: String,
    val notes: String,
    /** The release's page, for the notes the app cuts short. */
    val pageUrl: String?,
    val apk: UpdateAsset?,
    /** GitHub's own "pre-release" mark. A pre-release is never installed, even when its tag has no `-suffix`. */
    val prerelease: Boolean = false,
    /** v0.0.84: the SHA-256 of the APK when the release (or the personal channel) states it; checked after download. */
    val sha256: String? = null,
)

/**
 * Reads the GitHub Releases API's JSON.
 *
 * The API is outside the app's control: fields may be missing, `assets` may hold a checksum beside the APK, and a
 * release may be a draft or a pre-release. Parsing therefore tolerates unknown and missing fields and returns null
 * rather than throwing, so a changed response reads as "could not check" instead of crashing the settings screen.
 */
object ReleaseJson {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** `GET /releases/latest`'s object, or null when it is not a release the app can read. */
    fun parse(body: String): AppRelease? {
        val element = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
        return parseRelease(element)
    }

    /** `GET /releases`'s array, drafts and pre-releases left out, newest first. */
    fun parseList(body: String): List<AppRelease> {
        val array = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonArray ?: return emptyList()
        return array.mapNotNull { parseRelease(it as? JsonObject ?: return@mapNotNull null) }
            .filter { !it.prerelease && !it.version.isPrerelease }
            .sortedByDescending { it.version }
    }

    private fun parseRelease(o: JsonObject): AppRelease? {
        // A draft has not been published: it is not an answer to "what is the newest release".
        if (o.boolean("draft") == true) return null
        val tag = o.string("tag_name")?.trim().orEmpty()
        val version = SemVer.parse(tag) ?: return null
        val assets = (o["assets"] as? JsonArray)?.mapNotNull { asset -> asset as? JsonObject }?.mapNotNull { asset ->
            val name = asset.string("name")?.trim().orEmpty()
            val url = asset.string("browser_download_url")?.trim().orEmpty()
            if (name.isEmpty() || url.isEmpty()) null else UpdateAsset(name, url, asset.long("size") ?: 0L)
        } ?: emptyList()
        val body = o.string("body").orEmpty()
        return AppRelease(
            tag = tag,
            version = version,
            title = o.string("name")?.trim()?.takeIf { it.isNotEmpty() } ?: tag,
            notes = body,
            pageUrl = o.string("html_url")?.trim()?.takeIf { it.isNotEmpty() },
            apk = pickApk(assets),
            prerelease = o.boolean("prerelease") == true,
            sha256 = sha256Of(body),
        )
    }

    /** "SHA-256: <64 hex>" anywhere in the release notes (the form our releases are published with). */
    fun sha256Of(notes: String): String? =
        Regex("""(?i)sha-?256[^0-9a-f]{0,8}([0-9a-f]{64})""").find(notes)?.groupValues?.get(1)?.lowercase()

    /**
     * The APK to install out of [assets].
     *
     * A release may carry several files (a checksum, an upstream build, this fork's `-public` build). The exact
     * `OpenPhoneUse.apk` wins because that is the name the README's download button uses, then a `-public` build (the
     * one the maintainer publishes for this fork), then the largest `.apk` — never a `.sha256` or an archive.
     */
    fun pickApk(assets: List<UpdateAsset>): UpdateAsset? {
        val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        if (apks.isEmpty()) return null
        apks.firstOrNull { it.name.equals("OpenPhoneUse.apk", ignoreCase = true) }?.let { return it }
        apks.filter { it.name.contains("public", ignoreCase = true) }.maxByOrNull { it.size }?.let { return it }
        return apks.maxByOrNull { it.size }
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

    private fun JsonObject.boolean(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull()
}

/**
 * A release's notes as a few lines the settings screen can show: markdown taken out, the version's own title line
 * dropped (the card already says the version), cut at [maxChars] on a word boundary.
 */
object ReleaseNotes {

    fun summary(notes: String, maxChars: Int = 260): String {
        if (maxChars <= 0) return ""
        var text = notes.replace("\r\n", "\n").replace('\r', '\n')
        // The release's own first line repeats the version ("폰유즈 0.0.29 — …"), which the card shows above.
        text = text.trimStart().replace(Regex("""\A[^\n]*\b\d+(\.\d+)+\b[^\n]*\n"""), "")
        text = text.replace(Regex("""(?m)^\s{0,3}#{1,6}[^\n]*\n?"""), "")
        text = text.replace(Regex("""!\[[^\]]*]\([^)]*\)"""), "")
        text = text.replace(Regex("""\[([^\]]*)]\([^)]*\)"""), "$1")
        text = text.replace("**", "").replace("__", "").replace("`", "")
        text = text.replace(Regex("""(?m)^\s*[-*•]\s+"""), "· ")
        text = text.replace(Regex("""[ \t]+"""), " ")
        text = text.replace(Regex("""\n{2,}"""), "\n").trim()
        if (text.length <= maxChars) return text
        val cut = text.take(maxChars)
        val atWord = cut.lastIndexOfAny(charArrayOf(' ', '\n')).takeIf { it > maxChars / 2 } ?: cut.length
        return cut.take(atWord).trimEnd().trimEnd('·', ',', '.', '-') + "…"
    }
}
