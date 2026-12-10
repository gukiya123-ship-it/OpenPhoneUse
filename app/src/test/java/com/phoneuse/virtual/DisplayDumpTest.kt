package com.phoneuse.virtual

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Finding the overlay display in `dumpsys display`: it has to be found wherever it sits in a long One UI dump, and
 * the display the overlay setting created has to win over any other display that calls itself an overlay.
 */
class DisplayDumpTest {

    @Test fun findsTheOverlayDisplayOnATypicalDump() {
        val dump = buildString {
            append("Display Devices:\n")
            append("  DisplayDeviceInfo{\"Built-in Screen\", displayId 0}\n")
            append("Logical Displays:\n")
            append(block(0, "Built-in Screen"))
            append(block(2, "overlay:1080x2400/420"))
        }
        assertEquals(2, DisplayDump.overlayDisplayId(dump))
    }

    @Test fun findsAnOverlayFarBelowTheFirstScreenful() {
        // One UI reports enough displays (and fields) that the overlay starts well after line 120; the old reader
        // cut the dump there and never saw it, leaving the app "off" with the system's second screen up.
        val dump = buildString {
            append("Display Devices:\n")
            repeat(30) { i -> append("  DisplayDeviceInfo{\"Cast $i\", displayId ${i + 10}}\n") }
            append("Logical Displays:\n")
            repeat(6) { i -> append(block(i, "Display $i", fields = 40)) }
            append(block(7, "overlay:1080x2400/420", fields = 40))
        }
        assertTrueLong(dump)
        assertEquals(7, DisplayDump.overlayDisplayId(dump))
    }

    @Test fun theDisplayTheSettingMadeWinsOverAnotherOverlay() {
        val cast = block(5, "overlay:cast")
        val made = block(6, "overlay:1080x2400/420")
        assertEquals(6, DisplayDump.overlayDisplayId(cast + made))
        assertEquals(6, DisplayDump.overlayDisplayId(made + cast))
    }

    @Test fun anOlderBuildNamingItOverlayStillCounts() {
        assertEquals(3, DisplayDump.overlayDisplayId(block(0, "Built-in Screen") + block(3, "Overlay #1")))
    }

    @Test fun aDisplayWithoutAnIdFieldUsesItsHeader() {
        val dump = "Logical Displays:\n  Display 4:\n    mDisplayInfo=DisplayInfo{\"overlay:720x1280/320\"}\n"
        assertEquals(4, DisplayDump.overlayDisplayId(dump))
    }

    @Test fun noOverlayIsNull() {
        val dump = block(0, "Built-in Screen") + block(1, "HDMI Screen")
        assertNull(DisplayDump.overlayDisplayId(dump))
        assertNull(DisplayDump.overlayDisplayId(""))
        assertNull(DisplayDump.overlayDisplayId("no display information"))
    }

    @Test fun anOverlayMentionedOutsideAnyDisplayBlockIsIgnored() {
        val dump = "Display Devices:\n  DisplayDeviceInfo{\"overlay:1080x2400/420\", displayId 2}\n" + block(0, "Built-in Screen")
        assertNull(DisplayDump.overlayDisplayId(dump))
    }

    /** One logical display's block as the dump prints it, with [fields] extra field lines to make it long. */
    private fun block(id: Int, name: String, fields: Int = 0): String = buildString {
        append("  Display $id:\n")
        append("    mDisplayId=$id\n")
        append("    mDisplayGroupId=-1\n")
        append("    mDisplayToken=android.os.BinderProxy@1a2b3c\n")
        append("    mCurrentDisplayRect=Rect(0, 0 - 1080, 2400)\n")
        append("    mDisplayInfo=DisplayInfo{\"$name\", displayId $id, uniqueId \"$name\", app 1080 x 2400}\n")
        append("    mBaseDisplayInfo=DisplayInfo{\"$name\", displayId $id}\n")
        repeat(fields) { append("      preferMinimalPostProcessing=false\n") }
    }

    private fun assertTrueLong(dump: String) {
        val lines = dump.lines().size
        org.junit.Assert.assertTrue("the dump must run past 120 lines to cover the old cut: $lines", lines > 120)
    }
}
