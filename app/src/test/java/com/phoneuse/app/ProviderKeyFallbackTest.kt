package com.phoneuse.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.phoneuse.security.SecretBox
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A Keystore key this install can no longer open leaves the sealed value unreadable. A provider key then went out
 * blank and the provider answered 401 for a key the user had saved; the plain fallback copy keeps it usable.
 */
class ProviderKeyFallbackTest {
    private val prefs = MemoryPrefs()
    private val box = FlakyBox()
    private val settings = SettingsStore(prefs, box)

    /** In memory: DataStore's file storage can't replace an existing file on a Windows host (Android's rename can). */
    private class MemoryPrefs : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        private val lock = Mutex()
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            lock.withLock { transform(state.value).also { state.value = it } }
    }

    /** The Keystore after its key was lost or reset: nothing opens or seals any more. */
    private class FlakyBox : SecretBox {
        @Volatile var broken = false
        override fun seal(plain: String) = if (broken) throw IllegalStateException("keystore gone") else "sealed:$plain"
        override fun open(sealed: String): String? = when {
            broken -> null
            sealed.startsWith("sealed:") -> sealed.removePrefix("sealed:")
            else -> null
        }
    }

    @Test fun aProviderKeySurvivesAKeystoreThatCanNoLongerOpenIt() = runBlocking {
        settings.setProviderKey(AuthMode.GEMINI, "AIzaSy-test-key")
        assertEquals("AIzaSy-test-key", settings.providerKey(AuthMode.GEMINI).first())

        box.broken = true
        assertEquals("AIzaSy-test-key", settings.providerKey(AuthMode.GEMINI).first())
        assertEquals("AIzaSy-test-key", settings.readSecret(ModelProviders.KEY_GEMINI))
    }

    @Test fun aKeySavedWhileTheKeystoreIsBrokenIsStillStored() = runBlocking {
        box.broken = true
        settings.setProviderKey(AuthMode.COMPATIBLE, "ci_live_test")
        assertEquals("ci_live_test", settings.providerKey(AuthMode.COMPATIBLE).first())
    }

    @Test fun deletingAKeyDropsTheFallbackCopyToo() = runBlocking {
        settings.setProviderKey(AuthMode.GEMINI, "AIzaSy-test-key")
        settings.setProviderKey(AuthMode.GEMINI, "")
        box.broken = true
        assertEquals("", settings.providerKey(AuthMode.GEMINI).first())
        assertNull(settings.readSecret(ModelProviders.KEY_GEMINI))
    }

    @Test fun aKeyWithSpacesOrLineBreaksFromACopyIsStoredClean() = runBlocking {
        settings.setProviderKey(AuthMode.GEMINI, "  AIza\n Sy-test\tkey \n")
        assertEquals("AIzaSy-testkey", settings.providerKey(AuthMode.GEMINI).first())
    }

    /** Sign-in tokens stay sealed only: no plain copy of them is kept on the device. */
    @Test fun signInSecretsKeepNoPlainCopy() = runBlocking {
        settings.writeSecret(SettingsStore.KEY_PLAN_HOST, "urn:uuid:1")
        assertEquals("urn:uuid:1", settings.readSecret(SettingsStore.KEY_PLAN_HOST))
        assertNull(prefs.data.first()[stringPreferencesKey("plain_${SettingsStore.KEY_PLAN_HOST}")])
    }
}
