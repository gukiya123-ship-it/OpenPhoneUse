package com.phoneuse.virtual

import android.view.Surface
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.0.84: the background display's pure rules — flags, rotation, size parsing, and the wiring pins. */
class BackgroundDisplayPolicyTest {

    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).first { it.isFile }.readText()

    @Test
    fun trustedDisplayFlagsFollowTheAndroidVersion() {
        // Before Android 13 only the flags any uid may set.
        val old = ShizukuShellProtocol.displayFlags(32, trusted = true)
        assertTrue(old and ShizukuShellProtocol.FLAG_PUBLIC != 0)
        assertTrue(old and ShizukuShellProtocol.FLAG_OWN_CONTENT_ONLY != 0)
        assertTrue(old and ShizukuShellProtocol.FLAG_SUPPORTS_TOUCH != 0)
        assertTrue(old and ShizukuShellProtocol.FLAG_ROTATES_WITH_CONTENT != 0)
        assertTrue(old and ShizukuShellProtocol.FLAG_DESTROY_CONTENT_ON_REMOVAL != 0)
        assertTrue(old and ShizukuShellProtocol.FLAG_TRUSTED == 0)
        assertTrue(old and ShizukuShellProtocol.FLAG_OWN_FOCUS == 0)

        val trusted13 = ShizukuShellProtocol.displayFlags(33, trusted = true)
        assertTrue(trusted13 and ShizukuShellProtocol.FLAG_TRUSTED != 0)
        assertTrue(trusted13 and ShizukuShellProtocol.FLAG_OWN_DISPLAY_GROUP != 0)
        assertTrue(trusted13 and ShizukuShellProtocol.FLAG_ALWAYS_UNLOCKED != 0)
        assertTrue(trusted13 and ShizukuShellProtocol.FLAG_TOUCH_FEEDBACK_DISABLED != 0)
        assertTrue(trusted13 and ShizukuShellProtocol.FLAG_OWN_FOCUS == 0)

        val trusted14 = ShizukuShellProtocol.displayFlags(34, trusted = true)
        assertTrue(trusted14 and ShizukuShellProtocol.FLAG_OWN_FOCUS != 0)
        assertTrue(trusted14 and ShizukuShellProtocol.FLAG_STEAL_TOP_FOCUS_DISABLED != 0)

        // The untrusted retry drops every trusted-only flag (a shell without ADD_TRUSTED_DISPLAY).
        for (sdk in listOf(33, 34, 36)) {
            val retry = ShizukuShellProtocol.displayFlags(sdk, trusted = false)
            assertTrue(retry and ShizukuShellProtocol.FLAG_TRUSTED == 0)
            assertTrue(retry and ShizukuShellProtocol.FLAG_OWN_DISPLAY_GROUP == 0)
            assertTrue(retry and ShizukuShellProtocol.FLAG_ALWAYS_UNLOCKED == 0)
            assertTrue(retry and ShizukuShellProtocol.FLAG_OWN_FOCUS == 0)
            assertTrue(retry and ShizukuShellProtocol.FLAG_STEAL_TOP_FOCUS_DISABLED == 0)
            assertTrue(retry and ShizukuShellProtocol.FLAG_PUBLIC != 0)
        }
    }

    @Test
    fun onlyASecurityExceptionRetriesWithoutTrust() {
        assertTrue(ShizukuShellProtocol.deniedByPermission(SecurityException("no ADD_TRUSTED_DISPLAY")))
        assertTrue(ShizukuShellProtocol.deniedByPermission(IllegalStateException("wrapped", SecurityException("denied"))))
        assertFalse(ShizukuShellProtocol.deniedByPermission(IllegalStateException("other")))
    }

    @Test
    fun aRotatedBufferBecomesAnUprightFrameOfTheLogicalSize() {
        assertEquals(720 to 1600, BackgroundDisplayPolicy.uprightSize(720, 1600, Surface.ROTATION_0))
        assertEquals(1600 to 720, BackgroundDisplayPolicy.uprightSize(720, 1600, Surface.ROTATION_90))
        assertEquals(720 to 1600, BackgroundDisplayPolicy.uprightSize(720, 1600, Surface.ROTATION_180))
        assertEquals(1600 to 720, BackgroundDisplayPolicy.uprightSize(720, 1600, Surface.ROTATION_270))
        assertEquals(0, BackgroundDisplayPolicy.uprightDegrees(Surface.ROTATION_0))
        assertEquals(90, BackgroundDisplayPolicy.uprightDegrees(Surface.ROTATION_90))
        assertEquals(180, BackgroundDisplayPolicy.uprightDegrees(Surface.ROTATION_180))
        assertEquals(270, BackgroundDisplayPolicy.uprightDegrees(Surface.ROTATION_270))
    }

    @Test
    fun theStoredSizeIsParsedAndBadValuesAreRejected() {
        assertEquals(Triple(720, 1600, 280), BackgroundDisplayPolicy.parseSize("720x1600/280"))
        assertEquals(Triple(1080, 2400, 420), BackgroundDisplayPolicy.parseSize(" 1080x2400/420 "))
        assertNull(BackgroundDisplayPolicy.parseSize(null))
        assertNull(BackgroundDisplayPolicy.parseSize(""))
        assertNull(BackgroundDisplayPolicy.parseSize("720x1600"))
        assertNull(BackgroundDisplayPolicy.parseSize("0x1600/280"))
        assertNull(BackgroundDisplayPolicy.parseSize("720x1600/10"))
    }

    @Test
    fun theViewerDefaultsToTheSmallerPhoneLikeDisplay() {
        assertEquals(720, BackgroundDisplayPolicy.DEFAULT_WIDTH)
        assertEquals(1600, BackgroundDisplayPolicy.DEFAULT_HEIGHT)
        assertEquals(280, BackgroundDisplayPolicy.DEFAULT_DPI)
        // 720x1600 at 280dpi is the same 411x914dp layout a 1080x2400 420dpi phone gives.
        assertEquals(411, BackgroundDisplayPolicy.DEFAULT_WIDTH * 160 / BackgroundDisplayPolicy.DEFAULT_DPI)
        assertEquals(914, BackgroundDisplayPolicy.DEFAULT_HEIGHT * 160 / BackgroundDisplayPolicy.DEFAULT_DPI)
    }

    @Test
    fun theShellServiceHoldsTheVirtualDisplayWithTheMikaStructure() {
        val service = file("src/main/java/com/phoneuse/virtual/ShizukuShellService.kt")
        // The shell user's own VirtualDisplay (Mika's agent display structure): createVirtualDisplay on an app-side
        // ImageReader surface, trusted flags with an untrusted retry, fullscreen + local IME, per-display keep-awake.
        assertTrue(service.contains("displayManager.createVirtualDisplay("))
        assertTrue(service.contains("ShizukuShellProtocol.displayFlags(sdk, trusted = true)"))
        assertTrue(service.contains("ShizukuShellProtocol.displayFlags(sdk, trusted = false)"))
        assertTrue(service.contains("setWindowingMode"))
        assertTrue(service.contains("setDisplayImePolicy"))
        assertTrue(service.contains("userActivity"))
        assertTrue(service.contains("startActivityAsUser"))
        assertTrue(service.contains("setLaunchDisplayId(displayId)"))
        // The display id is only used for our own display and an app open on the main screen is not stolen.
        assertTrue(service.contains("inUseOnMain"))
        assertTrue(service.contains("TRANSACTION_CREATE_DISPLAY"))
        assertTrue(service.contains("TRANSACTION_START_APP"))
    }

    @Test
    fun theLinkCarriesTheDisplayCallsOverShizuku() {
        val link = file("src/main/java/com/phoneuse/virtual/ShizukuLink.kt")
        assertTrue(link.contains("TRANSACTION_CREATE_DISPLAY"))
        assertTrue(link.contains("TRANSACTION_RELEASE_DISPLAY"))
        assertTrue(link.contains("TRANSACTION_START_APP"))
        assertTrue(link.contains("surface.writeToParcel(data, 0)"))
    }

    @Test
    fun theBackgroundDisplayUsesTheVirtualDisplayFirstAndFallsBackToTheOverlay() {
        val display = file("src/main/java/com/phoneuse/virtual/BackgroundDisplay.kt")
        assertTrue(display.contains("ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)"))
        assertTrue(display.contains("ShizukuLink.createDisplay(imageReader.surface, width, height, dpi)"))
        assertTrue(display.contains("WorkFrameStore.publishBackground"))
        assertTrue(display.contains("ShizukuLink.releaseDisplay(id)"))
        // Shizuku's VirtualDisplay first, the overlay display only when it is not available.
        val enable = display.substringAfter("suspend fun enable(").substringBefore("private suspend fun enableVirtualDisplay(")
        assertTrue(enable.indexOf("ShizukuLink.isReady()") in 0 until enable.indexOf("enableOverlay("))
        // The overlay route's live feed is the shell screenshot poll.
        val feed = file("src/main/java/com/phoneuse/virtual/BackgroundFrameFeed.kt")
        assertTrue(feed.contains("screencap -d"))
        assertTrue(feed.contains("WorkFrameStore.publishBackground"))
    }

    @Test
    fun theAppStartsTheFeedAndRestoresTheBackgroundDisplay() {
        val app = file("src/main/java/com/phoneuse/PhoneUseApp.kt")
        assertTrue(app.contains("BackgroundFrameFeed.init(this)"))
        assertTrue(app.contains("BackgroundDisplay.initState(this)"))
        assertTrue(app.contains("BackgroundDisplay.syncIfNeeded(this@PhoneUseApp)"))
    }
}
