package com.phoneuse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The video tool is two shapes and one answer: the upload's start body, the generateContent body that carries the
 * uploaded file, and the text that comes back (with Gemini's own reason when it refuses). These tests pin them, so a
 * change in the API's spelling is caught here rather than on a phone with the user's holiday video.
 */
class VideoNotesTest {
    @Test fun aVideoFileIsNamedByItsType() {
        assertEquals("video/mp4", VideoNotes.mimeOf("VID_20261214_231500.mp4"))
        assertEquals("video/mp4", VideoNotes.mimeOf("clip.M4V"))
        assertEquals("video/quicktime", VideoNotes.mimeOf("IMG_0412.mov"))
        assertEquals("video/x-matroska", VideoNotes.mimeOf("show.mkv"))
        assertEquals("video/webm", VideoNotes.mimeOf("screen.webm"))
        assertNull(VideoNotes.mimeOf("photo.jpg"))
        assertNull(VideoNotes.mimeOf("no-extension"))
    }

    @Test fun aBigVideoIsRefusedBeforeItIsSent() {
        assertFalse(VideoNotes.tooBig(VideoNotes.MAX_BYTES))
        assertTrue(VideoNotes.tooBig(VideoNotes.MAX_BYTES + 1))
        assertEquals(120L * 1024 * 1024, VideoNotes.MAX_BYTES)
    }

    @Test fun theQuestionAsksForScenesTimesAndSpokenLines() {
        val ko = VideoNotes.prompt("")
        assertTrue(ko, ko.startsWith("이 동영상의 내용을 정리해 줘."))
        assertTrue(ko, "[mm:ss]" in ko)
        assertTrue(ko, "안 보임" in ko)
        val mine = VideoNotes.prompt("가격이 나오는 장면")
        assertTrue(mine, mine.startsWith("가격이 나오는 장면"))
        val en = VideoNotes.prompt("", "en")
        assertTrue(en, en.startsWith("Summarise this video."))
        assertTrue(en, "not visible" in en)
    }

    @Test fun theAnswerCarriesTheUploadedFileAndTheQuestion() {
        val body = VideoNotes.request("https://generativelanguage.googleapis.com/v1beta/files/abc", "video/mp4", "요약해줘").toString()
        assertTrue(body, "file_data" in body)
        assertTrue(body, "video/mp4" in body)
        assertTrue(body, "files/abc" in body)
        assertTrue(body, "요약해줘" in body)
        assertTrue(body, "generationConfig" in body)
    }

    @Test fun theUploadsNameAndStateAreReadBack() {
        val start = VideoNotes.uploadStartBody("VID_20261214.mp4").toString()
        assertTrue(start, "display_name" in start)
        assertTrue(start, "VID_20261214.mp4" in start)
        val uploaded = """{"file":{"name":"files/abc123","uri":"https://generativelanguage.googleapis.com/v1beta/files/abc123","mimeType":"video/mp4","state":"PROCESSING"}}"""
        assertEquals("files/abc123", VideoNotes.fileName(uploaded))
        assertNull(VideoNotes.fileName("not json"))
        assertEquals("ACTIVE", VideoNotes.state("""{"name":"files/abc123","state":"ACTIVE"}"""))
        assertNull(VideoNotes.state("no"))
    }

    @Test fun theModelsTextIsJoinedAndARefusalIsNamed() {
        val ok = """{"candidates":[{"content":{"parts":[{"text":"바다가 보여요. "},{"text":"[00:12] 파도"}]}}]}"""
        assertEquals("바다가 보여요. [00:12] 파도", VideoNotes.answer(ok))
        assertNull(VideoNotes.answer("""{"candidates":[]}"""))
        assertNull(VideoNotes.answer("""{"promptFeedback":{"blockReason":"SAFETY"}}"""))
        assertEquals("SAFETY", VideoNotes.blocked("""{"promptFeedback":{"blockReason":"SAFETY"}}"""))
        assertNull(VideoNotes.blocked(ok))
        val failed = """{"error":{"code":400,"message":"Unable to process input image.","status":"INVALID_ARGUMENT"}}"""
        assertEquals("Unable to process input image.", VideoNotes.error(failed))
        assertNull(VideoNotes.error("{}"))
    }
}
