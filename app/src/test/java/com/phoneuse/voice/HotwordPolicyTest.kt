package com.phoneuse.voice

import android.speech.SpeechRecognizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the loop does after each recognizer error. These are the rules that decide whether the wake word keeps
 * listening, gives the microphone back, or changes engines — the part of the service that cannot be watched on a
 * phone in a test.
 */
class HotwordPolicyTest {

    private fun retry(error: Int, engine: VoiceEngine? = VoiceEngine.OnDevice, failures: Int = 0, engineFailures: Int = 0) =
        HotwordPolicy.afterError(error, engine, failures, engineFailures)

    @Test fun silenceIsNotAFault() {
        for (error in listOf(SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
            val r = retry(error)
            assertFalse("engine must be kept on silence", r.fallback)
            assertFalse("the recognizer is reused on silence", r.recreate)
            assertFalse(r.micBusy)
            assertFalse(r.stop)
            assertEquals(HotwordPolicy.SILENCE_MS, r.delayMs)
        }
    }

    @Test fun repeatedSilenceBacksOff() {
        val r = retry(SpeechRecognizer.ERROR_NO_MATCH, failures = HotwordPolicy.FAILURES_BEFORE_SLOW + 1)
        assertEquals(HotwordPolicy.SLOW_MS, r.delayMs)
    }

    @Test fun aTakenMicrophoneCoolsDownInsteadOfChangingEngines() {
        val r = retry(SpeechRecognizer.ERROR_AUDIO, engine = VoiceEngine.OnDevice)
        assertTrue(r.micBusy)
        assertFalse("another app recording is not the engine's fault", r.fallback)
        assertFalse(r.recreate)
    }

    @Test fun lostPermissionStops() {
        assertTrue(retry(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS).stop)
    }

    @Test fun missingKoreanMovesToTheOtherEngine() {
        for (error in listOf(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)) {
            assertTrue("on-device has no Korean", retry(error, VoiceEngine.OnDevice).fallback)
        }
    }

    @Test fun anOnDeviceFailureFallsBackAtOnce() {
        // The fix for a Galaxy where the on-device recognizer kept failing: any error that is not silence or a
        // taken microphone hands the listening to the installed recognizer immediately, not after two more tries.
        for (error in listOf(
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_SERVER,
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
            SpeechRecognizer.ERROR_CLIENT,
        )) {
            val r = retry(error, VoiceEngine.OnDevice)
            assertTrue("error $error should give up the on-device engine", r.fallback)
            assertTrue(r.recreate)
        }
    }

    @Test fun theInstalledEngineIsKeptButGivenLongerBreaths() {
        val first = retry(SpeechRecognizer.ERROR_NETWORK, VoiceEngine.Service("com.google.android.googlequicksearchbox", "x"))
        assertFalse(first.fallback)
        assertEquals(HotwordPolicy.BUSY_MS, first.delayMs)
        val again = retry(SpeechRecognizer.ERROR_NETWORK, VoiceEngine.Service("p", "c"), engineFailures = 1)
        assertEquals(HotwordPolicy.SLOW_MS, again.delayMs)
    }

    @Test fun aBusyEngineGetsAFreshConnection() {
        val r = retry(SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
        assertTrue(r.recreate)
        assertEquals(HotwordPolicy.BUSY_MS, r.delayMs)
    }
}
