package com.phoneuse.memory

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.OffsetDateTime

/**
 * The long-term memory behaviour added for 0.0.28: hybrid matching (particles, app short forms, glued words),
 * reinforcement and time decay, a pin, tags/app packages, and the merge of a fact that changed.
 */
class MemoryLearningTest {
    private val now = OffsetDateTime.parse("2026-12-10T12:00:00+09:00").toInstant().toEpochMilli()
    private val day = 24L * 60 * 60 * 1000

    private fun mem(
        id: Long,
        text: String,
        kind: MemoryKind = MemoryKind.HABIT,
        confidence: Confidence = Confidence.SURE,
        updatedAt: Long = now,
        hits: Int = 0,
        usedAt: Long? = null,
        importance: Int = 0,
        pinned: Boolean = false,
        tags: String? = null,
        pkg: String? = null,
    ) = Memory(
        id = id, text = text, kind = kind, confidence = confidence, createdAt = updatedAt, updatedAt = updatedAt,
        hits = hits, usedAt = usedAt, importance = importance, pinned = pinned, tags = tags, packageName = pkg,
    )

    @Test fun anAppShortFormFindsTheAppName() {
        val delivery = mem(1, "배달의민족 주문할 때는 쿠폰함을 먼저 열기", pkg = "com.baemin.order")
        val other = mem(2, "쿠팡은 새벽배송", pkg = "com.coupang")
        val ranked = MemoryRanker.rank("배민 쿠폰 어디 있어", listOf(other, delivery), now)
        assertEquals(1L, ranked.first().memory.id)
        assertTrue(ranked.first().score > 0)
        // A package name matches too ("com.baemin" for a query naming the app's package).
        assertTrue(MemoryRanker.rank("com.baemin 주문", listOf(delivery), now).single().score > 0)
    }

    @Test fun wordsGluedTogetherStillMatch() {
        val m = mem(1, "엄마생신은 11월 20일")
        assertTrue(MemoryRanker.rank("엄마 생신 선물", listOf(m), now).single().score > 0)
    }

    @Test fun whatKeepsBeingUsedOutranksWhatNeverWas() {
        val used = mem(1, "엄마 생신은 11월 20일", hits = 6, usedAt = now - day)
        val unused = mem(2, "엄마 생신은 11월 20일", updatedAt = now - day)
        assertEquals(listOf(1L, 2L), MemoryRanker.rank("엄마 생신", listOf(unused, used), now).map { it.memory.id })
    }

    @Test fun aMemoryFadesWithTimeAndAPinHoldsItUp() {
        val old = mem(1, "선물 예산은 10만 원", updatedAt = now - 120 * day)
        val fresh = mem(2, "선물 예산은 10만 원", updatedAt = now - day)
        assertEquals(listOf(2L, 1L), MemoryRanker.rank("선물 예산", listOf(old, fresh), now).map { it.memory.id })

        val pinned = mem(3, "선물 예산은 10만 원", updatedAt = now - 200 * day, pinned = true)
        assertEquals(3L, MemoryRanker.rank("선물 예산", listOf(old, fresh, pinned), now).first().memory.id)
        // Even so, an unrelated question never brings a pinned memory up.
        assertTrue(MemoryRanker.top("날씨 어때", listOf(pinned), now = now).isEmpty())
    }

    @Test fun learnedIsUsedButAGuessWaits() {
        val learned = mem(1, "이 앱은 주문 완료까지 3번 확인해요", confidence = Confidence.LEARNED)
        val guess = mem(2, "이 앱은 주문 완료까지 4번 확인해요", confidence = Confidence.GUESS)
        val injected = MemoryRanker.top("주문 완료", listOf(learned, guess), now = now)
        assertEquals(listOf(1L), injected.map { it.memory.id })
        // The prompt says where it came from.
        assertTrue(MemoryRanker.line(learned).contains("실행 중 학습"))
    }

    @Test fun memoriesThatShareTagsOrAnAppAreRelated() = runBlocking {
        val store = InMemoryMemoryStore { now }
        val a = store.add(NewMemory("배달의민족 쿠폰은 쿠폰함에서", MemoryKind.APP_TIP, tags = "배달,쿠폰", packageName = "com.baemin.order"))
        val b = store.add(NewMemory("배달의민족은 최소 주문 1만 2천 원", MemoryKind.APP_TIP, tags = "배달", packageName = "com.baemin.order"))
        store.add(NewMemory("엄마 생신은 11월 20일", MemoryKind.PERSON))
        val related = store.related(store.get(a.id)!!)
        assertEquals(listOf(b.id), related.map { it.id })
    }

    @Test fun aFactThatChangedReplacesTheOldOne() = runBlocking {
        val store = InMemoryMemoryStore { now }
        val first = store.add(NewMemory("선물 예산은 보통 10만 원 안쪽", MemoryKind.HABIT, tags = "선물"))
        val again = store.add(NewMemory("선물 예산은 보통 15만 원 안쪽", MemoryKind.HABIT, tags = "선물"))
        assertFalse(again.created)
        assertEquals(first.id, again.id)
        assertEquals(1, store.observeOnce().size)
        assertTrue(store.get(first.id)!!.text.contains("15만"))
    }

    @Test fun twoDifferentFactsAboutOnePersonStayApart() = runBlocking {
        val store = InMemoryMemoryStore { now }
        store.add(NewMemory("엄마 생신은 11월 20일", MemoryKind.PERSON))
        store.add(NewMemory("엄마는 등산을 좋아해", MemoryKind.PERSON))
        assertEquals(2, store.observeOnce().size)
    }

    @Test fun aPinnedMemoryIsNotMergedAwayAndCanBeUnpinned() = runBlocking {
        val store = InMemoryMemoryStore { now }
        val m = store.add(NewMemory("선물 예산은 보통 10만 원 안쪽", MemoryKind.HABIT))
        assertTrue(store.setPinned(m.id, true))
        assertTrue(store.get(m.id)!!.pinned)
        assertEquals(100, store.get(m.id)!!.importance)
        store.add(NewMemory("선물 예산은 보통 15만 원 안쪽", MemoryKind.HABIT))
        assertEquals(2, store.observeOnce().size)
        assertTrue(store.setPinned(m.id, false))
        assertFalse(store.get(m.id)!!.pinned)
    }

    @Test fun usingAMemoryCounts() = runBlocking {
        val store = InMemoryMemoryStore { now }
        val id = store.add(NewMemory("엄마 생신은 11월 20일", MemoryKind.PERSON)).id
        store.touch(listOf(id))
        store.touch(listOf(id))
        assertEquals(2, store.get(id)!!.hits)
        assertNotNull(store.get(id)!!.usedAt)
    }

    @Test fun similarityIsConservative() {
        assertTrue(MemorySimilarity.alike("선물 예산은 10만 원", "선물 예산은 15만 원") > MemorySimilarity.SUBJECT)
        assertTrue(MemorySimilarity.alike("엄마 생신은 11월 20일", "엄마는 등산을 좋아해") < MemorySimilarity.SUBJECT)
        assertNull(MemorySecrets.refusal("선물 예산은 10만 원"))
    }
}
