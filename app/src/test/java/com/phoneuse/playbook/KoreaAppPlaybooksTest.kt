package com.phoneuse.playbook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The first-launch seed: every registry app gets a guide, a guide that is already there is never replaced, and the
 * second launch writes nothing.
 */
class KoreaAppPlaybooksTest {
    private fun root(): File = Files.createTempDirectory("korea-seed").toFile()

    @Test fun theFirstLaunchSeedsEveryApp() {
        val dir = root()
        val store = PlaybookStore.of(dir)
        assertEquals(KoreaApps.COUNT, KoreaAppPlaybooks.seed(store, dir))
        val files = File(dir, "playbooks").listFiles()!!.filter { it.name.endsWith(".md") }
        assertEquals(KoreaApps.COUNT, files.size)
        for (app in KoreaApps.apps) {
            val book = store.forPackage(app.packageName)
            assertTrue(app.packageName, book != null)
            assertEquals(app.label, book!!.app)
            assertTrue(book.body.contains(app.flows.first().take(10)))
        }
        assertTrue(KoreaAppPlaybooks.seeded(dir))
    }

    @Test fun aSecondLaunchWritesNothing() {
        val dir = root()
        val store = PlaybookStore.of(dir)
        KoreaAppPlaybooks.seed(store, dir)
        val marker = File(File(dir, "playbooks"), KoreaAppPlaybooks.MARKER)
        val before = marker.lastModified()
        val writes = KoreaAppPlaybooks.seed(store, dir)
        assertEquals(0, writes)
        assertEquals(before, marker.lastModified())
    }

    @Test fun theUsersOwnGuideIsNeverReplaced() {
        val dir = root()
        val store = PlaybookStore.of(dir)
        val mine = Playbook("카카오톡", "com.kakao.talk", "26.1.0", "1. 내가 녹화한 대화방 열기\n2. 전송 버튼")
        assertTrue(store.save(mine).isSuccess)
        KoreaAppPlaybooks.seed(store, dir)
        val after = store.forPackage("com.kakao.talk")
        assertEquals("26.1.0", after?.testedVersion)
        assertEquals(mine.body, after?.body)
        // …and the rest of the registry still arrived.
        assertEquals("builtin", store.forPackage("com.coupang.mobile")?.testedVersion)
    }

    @Test fun aMarkerWithoutTheGuidesIsRepaired() {
        val dir = root()
        val store = PlaybookStore.of(dir)
        KoreaAppPlaybooks.seed(store, dir)
        // Every guide is gone (a cleared app, a restored backup), but the marker says it was done.
        File(dir, "playbooks").listFiles()!!.filter { it.name.endsWith(".md") }.forEach { it.delete() }
        assertEquals(0, KoreaAppPlaybooks.seed(store, dir))
        // The repair is the forced path: it writes them again.
        assertEquals(KoreaApps.COUNT, KoreaAppPlaybooks.seed(store, dir, force = true))
        assertTrue(store.forPackage("com.nhn.android.nmap") != null)
    }

    @Test fun theMarkerIsNotAPlaybook() {
        val dir = root()
        KoreaAppPlaybooks.seed(PlaybookStore.of(dir), dir)
        val listed = PlaybookStore.of(dir).all()
        // all() lists markdown files only; the marker is invisible to it and to the model.
        assertEquals(KoreaApps.COUNT, listed.size)
        assertTrue(listed.none { it.packageName.isEmpty() })
    }

    @Test fun theRegistryNoteNeedsNoStore() {
        val note = KoreaAppPlaybooks.note("com.towneers.www")!!
        assertTrue(note.startsWith("[한국 앱 · com.towneers.www]"))
        assertTrue(note.contains("당근"))
        assertNull(KoreaAppPlaybooks.note("com.example.none"))
        assertNull(KoreaAppPlaybooks.note(null))
        // A guide for another app differs.
        assertNotEquals(note, KoreaAppPlaybooks.note("com.kakaopay.app"))
    }
}
