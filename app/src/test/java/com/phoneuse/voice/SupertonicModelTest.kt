package com.phoneuse.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files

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

    /**
     * A fresh install has no `files/tts/<model>` folder, and the first call used to die on `ENOENT (No such file or
     * directory)` when the download opened its stream there. The path the download writes through makes the folder.
     */
    @Test
    fun `a part path makes the model folder it writes into`() {
        val root = Files.createTempDirectory("supertonic-test").toFile()
        try {
            val dir = File(root, "tts/${SupertonicModel.NAME}")
            assertFalse(dir.exists())
            val target = SupertonicModel.partFile(dir, "tts.json")
            assertTrue("the folder is made before the file is opened", dir.isDirectory)
            assertEquals(dir, target.parentFile)
            // Exactly the call that failed before: a stream opened in a folder that did not exist.
            FileOutputStream(target).use { it.write(byteArrayOf(1, 2, 3)) }
            assertEquals(3L, target.length())
            for (part in SupertonicModel.PARTS) {
                assertEquals(dir, SupertonicModel.partFile(dir, part.name).parentFile)
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
