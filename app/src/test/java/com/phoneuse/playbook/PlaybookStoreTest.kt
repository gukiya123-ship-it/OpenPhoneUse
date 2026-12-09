package com.phoneuse.playbook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlaybookStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val guide = Playbook("토스", "viva.republica.toss", "9.1.0", "1. \"송금\"을 누른다.\n2. 금액을 넣는다.")

    @Test
    fun savesAndReadsBackOneGuidePerApp() {
        val store = PlaybookStore.of(tmp.root)
        assertTrue(store.save(guide).isSuccess)
        val read = store.forPackage("viva.republica.toss")
        assertNotNull(read)
        assertEquals(guide.body, read!!.body)
        assertEquals(1, store.all().size)
    }

    @Test
    fun rejectsBrokenFrontmatter() {
        assertTrue(
            PlaybookStore.parse("a.b.md", "app: A\npackage: a.b\ntested_version: 1\nbody").isFailure,
        )
        assertTrue(PlaybookStore.parse("c.d.md", "---\napp: C\n---\n\n1. step").isFailure)
        assertTrue(PlaybookStore.parse("e.f.md", "---\napp: E\npackage: e.f\ntested_version: 1\n---\n\n").isFailure)
    }

    @Test
    fun rejectsAnOversizedGuide() {
        val long = "1. " + "가".repeat(PlaybookStore.MAX_BYTES)
        val text = "---\napp: A\npackage: a.b\ntested_version: 1\n---\n\n$long"
        assertTrue(PlaybookStore.parse("a.b.md", text).isFailure)
    }

    @Test
    fun deleteRemovesTheFile() {
        val store = PlaybookStore.of(tmp.root)
        store.save(guide)
        assertTrue(store.delete("viva.republica.toss"))
        assertNull(store.forPackage("viva.republica.toss"))
    }

    @Test
    fun noteCarriesTheSteps() {
        val note = guide.note()
        assertTrue(note!!.contains("viva.republica.toss"))
        assertTrue(note.contains("송금"))
    }
}

class RoutineRecorderTest {
    @Test
    fun recordsLabelsAndScreensButNeverTypedText() {
        val recorder = RoutineRecorder("com.phoneuse")
        recorder.screen("viva.republica.toss", "토스")
        recorder.tap("viva.republica.toss", "송금", editable = false)
        recorder.tap("viva.republica.toss", "받는 사람 입력", editable = true)
        recorder.tap("viva.republica.toss", "다음", editable = false)
        val draft = recorder.build({ "토스" }, { "9.1.0" }).getOrThrow()
        assertEquals("viva.republica.toss", draft.packageName)
        assertTrue(draft.text.contains("송금"))
        assertTrue(draft.text.contains("다음"))
        assertTrue(!draft.text.contains("받는 사람 입력"))
        assertTrue(draft.text.contains("tested_version: 9.1.0"))
    }

    @Test
    fun personalLabelsAreDropped() {
        val recorder = RoutineRecorder("com.phoneuse")
        recorder.tap("a.b", "someone@example.com", editable = false)
        recorder.tap("a.b", "01012345678", editable = false)
        recorder.tap("a.b", "확인", editable = false)
        val text = recorder.build({ "A" }, { "1" }).getOrThrow().text
        // The personal labels are gone; only the tap the person made on 확인 is kept, plus one unlabeled tap.
        assertTrue(!text.contains("someone@example.com"))
        assertTrue(!text.contains("01012345678"))
        assertTrue(text.contains("확인"))
    }

    @Test
    fun ownAppAndTheShadeAreNotRecorded() {
        val recorder = RoutineRecorder("com.phoneuse")
        recorder.tap("com.phoneuse", "보내기", editable = false)
        recorder.tap("com.android.systemui", "알림", editable = false)
        assertTrue(recorder.build({ "A" }, { "1" }).isFailure)
    }
}
