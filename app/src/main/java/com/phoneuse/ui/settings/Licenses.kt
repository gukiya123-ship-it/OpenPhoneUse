package com.phoneuse.ui.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One bundled library as the AboutLibraries Gradle plugin lists it. */
data class LicensedLibrary(
    /** The Maven id the build resolved, e.g. "com.squareup.okhttp3:okhttp". */
    val uniqueId: String,
    val name: String,
    val version: String,
    /** Who wrote it, or the publisher; empty when the POM names nobody. */
    val author: String,
    /** Keys into [LicenseNotices.texts]. */
    val licenseIds: List<String>,
) {
    /** "okhttp 5.5.1 • Apache-2.0": what a row shows under no circumstance more than this line. */
    fun meta(licenseNames: (String) -> String): String =
        listOf(version, licenseIds.joinToString(", ") { licenseNames(it) }).filter { it.isNotEmpty() }.joinToString(" • ")
}

/** A licence the bundled libraries use; [text] is empty for licences only linked, not shipped. */
data class LicenseText(val id: String, val name: String, val url: String, val text: String)

/** The group a library belongs to on the licence screen, in the order it is shown. */
enum class LicenseCategory {
    /** androidx.*: the Android and Jetpack libraries every screen uses. */
    ANDROID,

    /** Kotlin's own runtime, coroutines and serialization. */
    KOTLIN,

    /** The AI SDK and the HTTP/JSON stack under it. */
    AI_NETWORK,

    /** Google Play services (place routines use its location API). */
    GOOGLE_PLAY,

    /** The OpenStreetMap map library. */
    MAP,

    /** Anything else that comes along with the build. */
    OTHER,
}

/** A category and the libraries in it: one section with a heading, its explanation and its rows. */
data class LicenseSection(val category: LicenseCategory, val libraries: List<LicensedLibrary>)

data class LicenseNotices(val sections: List<LicenseSection>, val texts: List<LicenseText>) {
    /** Every library, section after section: the count and the flat list some callers want. */
    val libraries: List<LicensedLibrary> get() = sections.flatMap { it.libraries }

    /** The licences [lib] comes under, in the order it lists them; a licence the file does not describe is skipped. */
    fun textsFor(lib: LicensedLibrary): List<LicenseText> =
        lib.licenseIds.mapNotNull { id -> texts.firstOrNull { it.id == id } }

    /** The licence names to show for [lib] (its ids when the file has no name for one). */
    fun licenseLabel(lib: LicensedLibrary): String = lib.licenseIds.joinToString(", ") { id ->
        texts.firstOrNull { it.id == id }?.name?.ifBlank { id } ?: id
    }
}

/**
 * Reads `aboutlibraries.json`, which the AboutLibraries plugin writes into res/raw from the release dependencies
 * on every build (app/build.gradle.kts), so the list follows libs.versions.toml without hand edits — nothing on
 * this screen is typed in by hand, and a library that is not in the build cannot appear.
 */
object Licenses {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(raw: String): LicenseNotices {
        val file = json.decodeFromString<File>(raw)
        val libraries = file.libraries.map { lib ->
            // A POM without a name falls back to the artifact id, as in "play-services-base".
            LicensedLibrary(
                uniqueId = lib.uniqueId,
                name = lib.name.ifBlank { lib.uniqueId.substringAfter(':') },
                version = lib.artifactVersion.orEmpty(),
                author = lib.developers.firstNotNullOfOrNull { it.name?.takeIf(String::isNotBlank) } ?: lib.organization?.name.orEmpty(),
                licenseIds = lib.licenses,
            )
        }.sortedBy { it.name.lowercase() }
        val used = libraries.flatMap { it.licenseIds }.toSet()
        val texts = file.licenses.filterKeys { it in used }.map { (id, l) ->
            LicenseText(id, l.name.ifBlank { id }, l.url.orEmpty(), l.content.orEmpty().trim())
        }.sortedBy { it.name.lowercase() }
        return LicenseNotices(sections(libraries), texts)
    }

    /** The libraries grouped into [LicenseCategory] sections, categories in enum order, empty ones left out. */
    fun sections(libraries: List<LicensedLibrary>): List<LicenseSection> {
        val byCategory = libraries.groupBy { categoryOf(it.uniqueId) }
        return LicenseCategory.entries.mapNotNull { category ->
            byCategory[category]?.takeIf { it.isNotEmpty() }?.let { LicenseSection(category, it) }
        }
    }

    /** Which section a library belongs to, decided from the Maven group of its id alone. */
    fun categoryOf(uniqueId: String): LicenseCategory {
        val id = uniqueId.lowercase()
        return when {
            id.startsWith("androidx.") -> LicenseCategory.ANDROID
            id.startsWith("org.jetbrains") -> LicenseCategory.KOTLIN
            id.startsWith("com.google.android.gms:") -> LicenseCategory.GOOGLE_PLAY
            id.startsWith("org.osmdroid") -> LicenseCategory.MAP
            id.startsWith("com.anthropic:") ||
                id.startsWith("com.squareup.") ||
                id.startsWith("com.fasterxml.jackson") ||
                id.startsWith("io.opentelemetry") ||
                id.startsWith("io.swagger") ||
                id.startsWith("com.github.victools") ||
                id.startsWith("com.standardwebhooks") ||
                id.startsWith("org.slf4j") -> LicenseCategory.AI_NETWORK
            else -> LicenseCategory.OTHER
        }
    }

    @Serializable
    private class File(val libraries: List<Library> = emptyList(), val licenses: Map<String, License> = emptyMap())

    @Serializable
    private class Library(
        val uniqueId: String,
        val name: String = "",
        val artifactVersion: String? = null,
        val developers: List<Person> = emptyList(),
        val organization: Person? = null,
        val licenses: List<String> = emptyList(),
    )

    @Serializable
    private class Person(val name: String? = null)

    @Serializable
    private class License(val name: String = "", val url: String? = null, val content: String? = null)
}

/**
 * The two screens of the licence page: the grouped list, and one library's licence text opened over it. Kept as a
 * plain class (no Android, no Compose) so the screen it drives and its back step are unit tested.
 */
class LicenseBrowser(private val notices: LicenseNotices) {
    /** The library whose detail is on screen, or null for the list. */
    var opened: LicensedLibrary? = null
        private set

    val isOpen: Boolean get() = opened != null

    fun open(lib: LicensedLibrary) {
        opened = lib
    }

    /** Back from the detail: true when it went back to the list, false when the page itself should close. */
    fun back(): Boolean {
        if (opened == null) return false
        opened = null
        return true
    }

    /** The licences of the opened library, in the order it lists them. */
    fun detail(): List<LicenseText> = opened?.let { notices.textsFor(it) } ?: emptyList()
}
