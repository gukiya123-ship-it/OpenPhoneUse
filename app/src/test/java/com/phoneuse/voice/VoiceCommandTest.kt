package com.phoneuse.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceCommandTest {
    @Test fun partialStartsTheClockWithoutDispatching() {
        val progress = HotwordProgress()
        progress.start(0)
        voice.accept("데이지야", 100)
        assertEquals(true, VoiceCommand.wakeOnly("데 이 지 야!"))
        assertEquals(false, VoiceCommand.wakeOnly("데이지야 지도 열어줘"))
        assertEquals(true, progress.partial("지도", 7000))
        assertEquals(false, progress.partial("지도", 8100))
        assertEquals(true, progress.stalled(8100, 1100))
        progress.partial("지도 열어", 8200)
        assertEquals("지도 열어줘", voice.accept("지도 열어줘", 9100, progress.beganAt!!))
        progress.start(10000)
        assertNull(progress.beganAt)
    }

    @Test fun stalledRecognitionAndRepeatedSpeechMisses() {
        val progress = HotwordProgress()
        progress.start(1)
        repeat(10) { assertEquals(false, progress.missed(false)) }
        assertEquals(true, progress.stalled(25001, 25000))
        progress.speech(25001)
        assertEquals(false, progress.stalled(25002, 25000))
        repeat(2) { assertEquals(false, progress.missed(true)) }
        assertEquals(true, progress.missed(true))
        progress.finalWords()
        assertEquals(false, progress.missed(true))
    }

    private val voice = VoiceCommand()

    @Test fun inlineAndDuplicate() {
        val order = "카톡으로 엄마한테 도착했다고 보내줘"
        assertEquals(order, voice.accept("데 이 지 야, $order", 0))
        assertNull(voice.accept("데이지 $order!", 100))
        assertEquals(order, voice.accept("데이지 $order", 15000))
    }

    @Test fun oneShotAndExpiry() {
        val order = "유튜브에서 노래 틀어줘"
        assertNull(voice.accept(order, 0))
        assertEquals("", voice.accept("데이지야!", 1))
        assertEquals(order, voice.accept(order, 7001))
        assertNull(voice.accept("지도 열어줘", 7002))
        voice.accept("데이지", 8000)
        assertNull(voice.accept("지도 열어줘", 15001))
        voice.accept("데이지", 16000)
        voice.cancel()
        assertNull(voice.accept("지도 열어줘", 16001))
    }

    @Test fun finalCanArriveAfterDeadlineOnlyForTimelySpeech() {
        voice.accept("데이지야", 100)
        assertEquals("일정 확인해", voice.accept("일정 확인해", 9000, 7099))
        voice.accept("데이지야", 10000)
        assertNull(voice.accept("날씨 알려줘", 18500, 17001))
    }

    @Test fun ignoresConversation() {
        listOf("", "음", "데이지야 아", "데이지야 오늘 좋네", "그 데이지야 지도 열어줘", "데이지야 줘")
            .forEach { assertNull(voice.accept(it, 0)) }
    }
}
