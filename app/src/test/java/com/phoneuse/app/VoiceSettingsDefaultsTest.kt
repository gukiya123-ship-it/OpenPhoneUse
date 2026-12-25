package com.phoneuse.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.phoneuse.security.SecretBox
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two voice/agent switches of 0.0.38: the supervisor harness is off until asked for (it adds a model call in
 * front of every task), and the dictation cleanup is on by default (it leaves the words alone when it cannot run).
 */
class VoiceSettingsDefaultsTest {
    private val prefs = MemoryPrefs()
    private val settings = SettingsStore(prefs, PlainBox())

    private class MemoryPrefs : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        private val lock = Mutex()
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            lock.withLock { transform(state.value).also { state.value = it } }
    }

    private class PlainBox : SecretBox {
        override fun seal(plain: String) = "sealed:$plain"
        override fun open(sealed: String): String? = sealed.removePrefix("sealed:").takeIf { sealed.startsWith("sealed:") }
    }

    @Test fun theHarnessIsOffOnANewInstall() = runBlocking {
        assertFalse(settings.harnessOn.first())
        assertFalse(SettingsStore.DEFAULT_HARNESS_ON)
    }

    @Test fun theHarnessStaysOnOnceTheUserTurnsItOn() = runBlocking {
        settings.setHarnessOn(true)
        assertTrue(settings.harnessOn.first())
        settings.setHarnessOn(false)
        assertFalse(settings.harnessOn.first())
    }

    @Test fun dictationCleanupIsOnByDefault() = runBlocking {
        assertTrue(settings.voicePolish.first())
        assertTrue(SettingsStore.DEFAULT_VOICE_POLISH)
    }

    @Test fun dictationCleanupCanBeTurnedOff() = runBlocking {
        settings.setVoicePolish(false)
        assertFalse(settings.voicePolish.first())
    }

    /** v0.0.85 ("호출어도 잘 작동되는지 그리고 그렇게 세팅되게 만들어줘"): wake word "데이지야" is on by default; an
     * explicit switch-off is kept. */
    @Test fun wakeWordIsOnByDefaultAndAnOffIsKept() = runBlocking {
        assertTrue(SettingsStore.DEFAULT_HOTWORD)
        assertTrue(settings.hotword.first())
        settings.setHotword(false)
        assertFalse(settings.hotword.first())
        settings.setHotword(true)
        assertTrue(settings.hotword.first())
    }
}
