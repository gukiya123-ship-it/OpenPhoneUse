package com.phoneuse.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The model's manifest: what a first call downloads, and that the addresses and sizes are the release's own. A wrong
 * size here would make the engine fail to build with a message far less clear than this test.
 */
class SupertonicModelTest {

    @Test
    fun `the download is the seven files the engine reads`() {
        val names = SupertonicModel.PARTS.map { it.name }
        assertEquals(
            listOf(
                "tts.json",
                "unicode_indexer.bin",
                "voice.bin",
                "duration_predictor.int8.onnx",
                "vocoder.int8.onnx",
                "text_encoder.int8.onnx",
                "vector_estimator.int8.onnx",
            ),
            names,
        )
    }

    @Test
    fun `total is the sum of the parts, and each address points at its own file`() {
        assertEquals(SupertonicModel.PARTS.sumOf { it.bytes }, SupertonicModel.TOTAL_BYTES)
        // About 138 MB: too much for the APK, which is why it is fetched on the first call.
        assertTrue(SupertonicModel.TOTAL_BYTES in 130_000_000..150_000_000)
        for (part in SupertonicModel.PARTS) {
            assertTrue(part.url.startsWith("https://") && part.url.endsWith("/" + part.name))
            assertTrue(part.bytes > 0)
        }
    }

    @Test
    fun `the smallest files come first so the progress moves at once`() {
        val sizes = SupertonicModel.PARTS.map { it.bytes }
        assertEquals(sizes.sorted(), sizes)
    }
}
