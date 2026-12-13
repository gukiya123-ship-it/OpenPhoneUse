package com.phoneuse.app

import android.content.Context
import java.util.Properties

/**
 * A personal build's keys, read from `assets/personal.properties` inside the APK when the build was packaged with one.
 *
 * Usually the keys come from `local.properties` at compile time (see the buildConfigFields in app/build.gradle.kts).
 * This is the other way in, for a build made without them on the machine: the same file put into the finished APK's
 * assets before signing. Both paths end in the same settings fields ([SettingsStore.providerKey], [SettingsStore.liveApiKey]),
 * and a saved key is never overwritten, so an update that carries a file again changes nothing the user edited.
 *
 * The file holds only the owner's own keys and their update address:
 *
 *     cheaperinference.apiKey=...
 *     gemini.apiKey=key1,key2,key3
 *     personal.updateUrl=https://...
 *
 * A public APK has no such file, and every read here returns empty. Nothing is logged, and the values never leave the
 * process except as the settings they seed.
 */
object PersonalSeed {
    private const val ASSET = "personal.properties"

    @Volatile
    private var values: Map<String, String> = emptyMap()

    /** Read once at startup, before anything asks for a key. Unreadable or absent means a public build. */
    fun load(context: Context) {
        if (values.isNotEmpty()) return
        values = try {
            val props = Properties()
            context.applicationContext.assets.open(ASSET).use { props.load(it) }
            props.stringPropertyNames().associateWith { props.getProperty(it).orEmpty() }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun get(key: String): String = values[key]?.trim().orEmpty()

    /** True when this APK was packaged with the owner's file: what makes it a personal build for updates. */
    val active: Boolean get() = values.isNotEmpty()
}
