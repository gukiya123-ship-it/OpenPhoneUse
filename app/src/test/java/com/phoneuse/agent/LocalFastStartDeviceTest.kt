package com.phoneuse.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The device commands the phone carries out itself, in a tenth of a second: a volume level, an alarm, a timer, a
 * number to call, a settings panel. Only the message *is* the command; a sentence with a second clause goes to the
 * agent as before.
 */
class LocalFastStartDeviceTest {
    @Test
    fun `a volume level or a step is a command`() {
        assertEquals(LocalFastStart.Command.Volume(30), LocalFastStart.parse("볼륨 30%"))
        assertEquals(LocalFastStart.Command.Volume(30), LocalFastStart.parse("음량 30으로"))
        assertEquals(LocalFastStart.Command.Volume(-1, step = 1), LocalFastStart.parse("볼륨 올려"))
        assertEquals(LocalFastStart.Command.Volume(-1, step = -1), LocalFastStart.parse("소리 좀 줄여"))
        assertNull(LocalFastStart.parse("볼륨 130%"))
    }

    @Test
    fun `an alarm time is a command`() {
        assertEquals(LocalFastStart.Command.Alarm(7, 0), LocalFastStart.parse("7시 알람"))
        assertEquals(LocalFastStart.Command.Alarm(7, 30), LocalFastStart.parse("오전 7시 30분 알람 맞춰"))
        assertEquals(LocalFastStart.Command.Alarm(19, 0), LocalFastStart.parse("오후 7시 알람 맞추줘".replace("맞추줘", "맞춰줘")))
        assertEquals(LocalFastStart.Command.Alarm(22, 15, dayOffset = 1), LocalFastStart.parse("내일 오후 10시 15분 알람"))
    }

    @Test
    fun `a countdown is a command`() {
        assertEquals(LocalFastStart.Command.Timer(600), LocalFastStart.parse("10분 타이머"))
        assertEquals(LocalFastStart.Command.Timer(90), LocalFastStart.parse("90초 타이머 맞춰"))
        assertNull(LocalFastStart.parse("5000분 타이머"))
    }

    @Test
    fun `a number to call opens the dialer`() {
        assertEquals(LocalFastStart.Command.Dial("010-1234-5678"), LocalFastStart.parse("010-1234-5678로 전화"))
        assertEquals(LocalFastStart.Command.Dial("01012345678"), LocalFastStart.parse("01012345678 전화 걸어"))
        // A name is not a number: finding who it is needs the contact list, and that is the agent's job.
        assertNull(LocalFastStart.parse("엄마한테 전화"))
    }

    @Test
    fun `the wifi and bluetooth switches open their own panel`() {
        assertEquals(LocalFastStart.Command.SettingsPanel("wifi"), LocalFastStart.parse("와이파이 켜"))
        assertEquals(LocalFastStart.Command.SettingsPanel("bluetooth"), LocalFastStart.parse("블루투스 꺼"))
    }

    @Test
    fun `a sentence with more in it is not a device command`() {
        assertNull(LocalFastStart.parse("9시 알람 맞추고 음악 틀어줘"))
        assertNull(LocalFastStart.parse("볼륨 30%로 하고 유튜브 열어"))
        assertNull(LocalFastStart.parse("와이파이 끄고 데이터 켜"))
        // An ordinary sentence that merely mentions one of the words is not it either.
        assertNull(LocalFastStart.parse("오늘 와이파이가 너무 느려"))
    }
}
