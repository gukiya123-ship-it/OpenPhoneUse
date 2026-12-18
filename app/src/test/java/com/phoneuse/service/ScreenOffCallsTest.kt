package com.phoneuse.service

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.77, the owner: "폰 화면 꺼져도 돌아가게" and "작업중에 통화시 자꾸 끊겨".
 *
 * The screen going off must not stop a task, the wake word or a call: the CPU stays awake with a partial wake lock,
 * the Wi-Fi radio with a Wi-Fi lock (Doze / Wi-Fi power save otherwise park it between packets), and a call holds
 * the keep-alive for as long as it runs. No virtual display is involved — the real screen's off state is left alone.
 */
class ScreenOffCallsTest {

    private fun source(relative: String): String =
        listOf(File(relative), File("app/$relative")).first { it.isFile }.readText()

    @Test fun theKeepAliveServiceHoldsAWifiLockNextToTheCpuWakeLock() {
        val keep = source("src/main/java/com/phoneuse/service/KeepAliveService.kt")
        assertTrue(keep.contains("WifiManager.WifiLock"))
        assertTrue(keep.contains("WIFI_MODE_FULL_LOW_LATENCY"))
        assertTrue(keep.contains("object WifiLocks"))
        assertTrue(keep.contains("holdWifiLock()"))
        assertTrue(keep.contains("WifiLocks.release(wifi)"))
        // Held again on every start: the system may have dropped the lock while the service sat idle.
        assertTrue(keep.contains("holdWifiLock()"))
    }

    @Test fun aLiveCallHoldsTheKeepAliveForItsWholeLength() {
        val call = source("src/main/java/com/phoneuse/voice/CallService.kt")
        assertTrue(call.contains("KeepAlive.acquire(this, com.phoneuse.service.KeepAlive.CALL_REASON)"))
        assertTrue(call.contains("KeepAlive.release(this, com.phoneuse.service.KeepAlive.CALL_REASON)"))
        assertTrue(KeepAlive.CALL_REASON != KeepAlive.SETTING_REASON)
        // The call service is still a microphone foreground service.
        val manifest = source("src/main/AndroidManifest.xml")
        val service = manifest.substringAfter("voice.CallService").substringBefore("</service>")
        assertTrue(service.contains("foregroundServiceType=\"microphone\""))
        assertTrue(manifest.contains("android.permission.WAKE_LOCK"))
        assertTrue(manifest.contains("android.permission.ACCESS_WIFI_STATE") || manifest.contains("CHANGE_WIFI_STATE"))
    }

    @Test fun theWakeWordHoldsAWifiLockWithItsWakeLock() {
        val hot = source("src/main/java/com/phoneuse/voice/HotwordService.kt")
        assertTrue(hot.contains("WifiLocks.acquire(this, WAKE_LOCK_TAG)"))
        assertTrue(hot.contains("WifiLocks.release(wifiLock)"))
    }

    @Test fun noVirtualDisplayIsBroughtBackForScreenOff() {
        // The owner had virtual displays removed on 12/12: the screen-off work is wake locks only.
        val keep = source("src/main/java/com/phoneuse/service/KeepAliveService.kt")
        assertFalse(keep.contains("VirtualDisplay"))
        val app = source("src/main/java/com/phoneuse/PhoneUseApp.kt")
        assertFalse(app.contains("VirtualDisplay"))
    }
}
