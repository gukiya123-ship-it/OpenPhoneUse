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

    @Test fun anOlderBuiltinGuideIsRefreshedButARecordedOneIsKept() {
        // v0.0.64: the guides changed, so an install that carries the older seed gets the new text — while a guide
        // the user recorded (or the model wrote) is still theirs.
        val dir = root()
        assertTrue(PlaybookStore.of(dir).save(Playbook("카카오톡", "com.kakao.talk", KoreaApp.BUILTIN_VERSION, "1. 예전 안내")).isSuccess)
        assertTrue(PlaybookStore.of(dir).save(Playbook("쿠팡", "com.coupang.mobile", "26.1.0", "1. 내가 녹화한 주문")).isSuccess)
        // The marker of the older seed: this is an upgrade, not a first launch.
        File(File(dir, "playbooks"), KoreaAppPlaybooks.MARKER).writeText("1")

        assertTrue(KoreaAppPlaybooks.seed(PlaybookStore.of(dir), dir) >= 1)

        val talk = PlaybookStore.of(dir).forPackage("com.kakao.talk")!!
        assertNotEquals("1. 예전 안내", talk.body)
        assertTrue(talk.body.contains(KoreaApps.byPackage("com.kakao.talk")!!.flows.first().take(10)))
        assertEquals("1. 내가 녹화한 주문", PlaybookStore.of(dir).forPackage("com.coupang.mobile")!!.body)
    }

    @Test fun theOlderSeedIsRefreshedToTheFieldDetail() {
        // v0.0.66 raises the seed to 3, so a phone that already carries the v0.0.65 seed (2) gets the new guide text
        // on the next launch — while a recorded routine and a guide the model wrote stay as they are.
        assertEquals(3, KoreaAppPlaybooks.SEED_VERSION)
        val dir = root()
        assertTrue(PlaybookStore.of(dir).save(Playbook("쿠팡", "com.coupang.mobile", KoreaApp.BUILTIN_VERSION, "1. v0.0.65 안내")).isSuccess)
        assertTrue(PlaybookStore.of(dir).save(Playbook("당근", "com.towneers.www", "26.1.0", "1. 내가 녹화한 거래")).isSuccess)
        File(File(dir, "playbooks"), KoreaAppPlaybooks.MARKER).writeText("2")

        assertTrue(KoreaAppPlaybooks.seed(PlaybookStore.of(dir), dir) >= 1)

        assertEquals("3", File(File(dir, "playbooks"), KoreaAppPlaybooks.MARKER).readText().trim())
        val coupang = PlaybookStore.of(dir).forPackage("com.coupang.mobile")!!
        assertNotEquals("1. v0.0.65 안내", coupang.body)
        assertTrue(coupang.body.contains("와우 가입하고 할인 구매"))
        assertEquals("1. 내가 녹화한 거래", PlaybookStore.of(dir).forPackage("com.towneers.www")!!.body)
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
