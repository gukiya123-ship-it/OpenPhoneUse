package com.phoneuse.update

import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateTextTest {

    @Test fun sizesReadLikeADownload() {
        assertEquals("24.2MB", UpdateText.size(25_349_500))
        assertEquals("780KB", UpdateText.size(798_720))
        assertEquals("512B", UpdateText.size(512))
        assertEquals("—", UpdateText.size(0))
        assertEquals("—", UpdateText.size(-1))
    }

    @Test fun thePercentageStaysInRange() {
        assertEquals(0, UpdateText.percent(0, 0))
        assertEquals(0, UpdateText.percent(0, 100))
        assertEquals(50, UpdateText.percent(50, 100))
        assertEquals(100, UpdateText.percent(100, 100))
        assertEquals(100, UpdateText.percent(120, 100))
        assertEquals(0, UpdateText.percent(10, 0))
    }

    @Test fun theProgressLineHasBothNumbersAndTheShare() {
        assertEquals("12.2MB / 24.2MB · 50%", UpdateText.progress(12_800_000, 25_349_500))
        // A server that sends no length: only what has arrived so far.
        assertEquals("512B", UpdateText.progress(512, 0))
    }

    @Test fun theVersionLineIsTheTagShape() {
        assertEquals("v0.0.29", UpdateText.versionLine(SemVer(0, 0, 29)))
    }
}
