package com.phoneuse.files

import org.junit.Assert.assertEquals
import org.junit.Test

class ImageDownscalerTest {
    // v0.0.77: 1024 px (was 1280) — still readable, a smaller upload.
    @Test fun longEdgeBecomes1024KeepingAspect() {
        assertEquals(1024 to 768, ImageDownscaler.targetSize(4032, 3024))
        assertEquals(576 to 1024, ImageDownscaler.targetSize(1440, 2560))
        assertEquals(1024 to 1024, ImageDownscaler.targetSize(3000, 3000))
    }

    @Test fun smallImagesAreNotUpscaledUnlessAsked() {
        assertEquals(800 to 600, ImageDownscaler.targetSize(800, 600))
        assertEquals(1024 to 1024, ImageDownscaler.targetSize(1280, 1280))
        // A PDF page (points) is rendered up to the same long edge.
        assertEquals(791 to 1024, ImageDownscaler.targetSize(612, 792, upscale = true))
    }

    @Test fun extremeAspectKeepsAtLeastOnePixel() {
        assertEquals(1024 to 1, ImageDownscaler.targetSize(100_000, 10))
        assertEquals(1 to 1, ImageDownscaler.targetSize(0, 0))
    }

    @Test fun sampleSizeIsLargestPowerOfTwoStillCoveringTheTarget() {
        // 4032 / 2 = 2016 ≥ 1024, / 4 = 1008 < 1024.
        assertEquals(2, ImageDownscaler.sampleSize(4032, 3024, 1024))
        assertEquals(1, ImageDownscaler.sampleSize(1000, 800, 1024))
        // Thumbnails: 4032 → 504 ≥ 352 at 8, 252 at 16.
        assertEquals(8, ImageDownscaler.sampleSize(4032, 3024, 352))
    }
}
