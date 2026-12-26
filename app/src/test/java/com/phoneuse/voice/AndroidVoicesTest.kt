package com.phoneuse.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.95 — which of the phone's own TTS voices is picked as the fallback (and as the "기기 기본 음성" choice):
 * Korean only, never a voice whose data is not installed, Google's Korean network voices (ko-kr-x-…-network) on top
 * of the local synth, higher quality first, lower latency last. Pure — no engine needed.
 */
class AndroidVoicesTest {

    private fun c(
        name: String,
        locale: String = "ko-KR",
        quality: Int = 400,
        network: Boolean = false,
        notInstalled: Boolean = false,
        latency: Int = 100,
    ) = AndroidVoices.Candidate(name, locale, quality, network, notInstalled, latency)

    @Test fun theKoreanNetworkVoiceBeatsTheLocalSynth() {
        val local = c("ko-kr-x-kob-local")
        val network = c("ko-kr-x-kob-network", network = true)
        assertTrue(AndroidVoices.score(network) > AndroidVoices.score(local))
        assertEquals(network, AndroidVoices.best(listOf(local, network)))
    }

    @Test fun anotherLanguageIsNeverPicked() {
        val english = c("en-us-x-sfg-network", locale = "en-US", network = true)
        val korean = c("ko-kr-x-ism-local", quality = 300)
        assertEquals(Int.MIN_VALUE, AndroidVoices.score(english))
        assertEquals(korean, AndroidVoices.best(listOf(english, korean)))
        assertNull(AndroidVoices.best(listOf(english)))
    }

    @Test fun aVoiceWhoseDataIsNotInstalledIsSkipped() {
        val missing = c("ko-kr-x-kod-network", network = true, notInstalled = true)
        val installed = c("ko-kr-x-ism-local")
        assertEquals(Int.MIN_VALUE, AndroidVoices.score(missing))
        assertEquals(installed, AndroidVoices.best(listOf(missing, installed)))
    }

    @Test fun higherQualityWinsAndLowerLatencyBreaksATie() {
        val low = c("ko-kr-x-koc-local", quality = 300)
        val high = c("ko-kr-x-ism-local", quality = 500)
        assertTrue(AndroidVoices.score(high) > AndroidVoices.score(low))
        assertEquals(high, AndroidVoices.best(listOf(low, high)))
        val quick = c("ko-kr-x-a-local", latency = 100)
        val slow = c("ko-kr-x-b-local", latency = 500)
        assertTrue(AndroidVoices.score(quick) > AndroidVoices.score(slow))
    }

    @Test fun aNeuralOrNaturalNameIsPreferredAndSamsungNamedVoicesGetTheTieBreak() {
        val plain = c("ko-kr-x-aaa-local")
        val neural = c("ko-kr-x-bbb-neural")
        assertTrue(AndroidVoices.score(neural) > AndroidVoices.score(plain))
        val samsung = c("SMTko_kr-01")
        val generic = c("ko-kr-x-aaa-local")
        assertTrue(AndroidVoices.score(samsung) > AndroidVoices.score(generic))
    }

    @Test fun koreanLocaleTagsAreRecognised() {
        assertTrue(AndroidVoices.isKorean("ko"))
        assertTrue(AndroidVoices.isKorean("ko-KR"))
        assertTrue(AndroidVoices.isKorean("ko_KR"))
        assertTrue(!AndroidVoices.isKorean("en-US"))
        assertTrue(!AndroidVoices.isKorean(""))
    }
}
