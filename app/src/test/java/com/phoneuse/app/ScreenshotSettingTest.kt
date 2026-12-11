package com.phoneuse.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.phoneuse.agent.ScreenshotMode
import com.phoneuse.security.SecretBox
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Settings "모델에 보내는 화면 내용": a fresh install runs in Auto, the old on/off switch still reads as what it meant,
 * and a choice the user made stays.
 */
class ScreenshotSettingTest {
    private class MemoryPrefs : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        private val lock = Mutex()
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            lock.withLock { transform(state.value).also { state.value = it } }
    }

    private val box = object : SecretBox {
        override fun seal(plain: String) = plain
        override fun open(sealed: String): String? = sealed
    }
    private val prefs = MemoryPrefs()
    private val settings = SettingsStore(prefs, box)
    private val key = stringPreferencesKey("screen_content")

    /** What an older build of the app left in the settings store. */
    private fun stored(value: String?) = runBlocking {
        prefs.updateData { p ->
            p.toMutablePreferences().also { if (value == null) it.remove(key) else it[key] = value }
        }
    }

    @Test fun freshInstallIsAuto() = runBlocking {
        assertEquals(ScreenshotMode.AUTO, settings.screenshotMode.first())
    }

    @Test fun theOldOnOffSwitchKeepsItsMeaning() = runBlocking {
        stored("ALL")
        assertEquals(ScreenshotMode.ALWAYS, settings.screenshotMode.first())
        stored("TEXT_ONLY")
        assertEquals(ScreenshotMode.OFF, settings.screenshotMode.first())
    }

    @Test fun aSavedChoiceStays() = runBlocking {
        for (mode in ScreenshotMode.entries) {
            settings.setScreenshotMode(mode)
            assertEquals(mode, settings.screenshotMode.first())
        }
    }

    @Test fun anUnreadableValueFallsBackToAuto() = runBlocking {
        stored("SOMETHING_ELSE")
        assertEquals(ScreenshotMode.AUTO, settings.screenshotMode.first())
    }
}
