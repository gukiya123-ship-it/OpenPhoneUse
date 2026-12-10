package com.phoneuse.memory

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryManagerTest {
    private var nextId = 1L

    private fun memory(
        content: String,
        scope: MemoryScope = MemoryScope.GLOBAL,
        pkg: String? = null,
        hits: Int = 0,
        updated: Long = nextId.toLong(),
    ) = AgentMemory(nextId++, scope, pkg, content, MemorySource.USER, hits, 0, updated)

    @Test
    fun rankKeepsGlobalsAndOnlyTheAppsOwnMemories() {
        val mine = memory("쿠팡에서 장바구니에 담는 법: 검색 → 상품 → 담기", MemoryScope.APP, "com.coupang.mobile")
        val other = memory("배달의민족 주소 바꾸기", MemoryScope.APP, "com.baemin")
        val global = memory("결제 수단을 고를 땐 카카오페이로")
        val picked = MemoryManager.rank("com.coupang.mobile", "쿠팡 장바구니에 담아줘", listOf(mine, other, global))
        assertTrue(mine in picked)
        assertTrue(global in picked)
        assertTrue(other !in picked)
    }

    @Test
    fun rankPutsTheBestMatchFirst() {
        val weak = memory("쿠팡 앱 알림 끄기")
        val strong = memory("쿠팡 장바구니에서 상품 담기: 검색 → 상품 → 담기", MemoryScope.APP, "com.coupang.mobile")
        val picked = MemoryManager.rank("com.coupang.mobile", "쿠팡 장바구니에 담아줘", listOf(weak, strong))
        assertEquals(strong, picked.first())
    }

    @Test
    fun noteNamesWhereEachMemoryApplies() {
        assertNull(MemoryManager.note(emptyList()))
        val app = memory("검색 → 상품 → 담기", MemoryScope.APP, "com.coupang.mobile")
        val global = memory("결제는 카카오페이로")
        val note = MemoryManager.note(listOf(global, app))!!
        assertTrue(note.startsWith("[작업 기억]"))
        assertTrue("전체: 결제는 카카오페이로" in note)
        assertTrue("이 앱: 검색 → 상품 → 담기" in note)
    }

    @Test
    fun learnsOneLineFromASuccessfulRun() {
        val learned = MemoryManager.learnable(
            "com.coupang.mobile",
            "장바구니에 담았어요.",
            listOf("검색", "상품 열기", "장바구니 담기"),
        )
        assertNotNull(learned)
        assertEquals("com.coupang.mobile", learned!!.packageName)
        assertEquals("장바구니에 담았어요. → 검색 → 상품 열기 → 장바구니 담기", learned.content)
    }

    @Test
    fun doesNotLearnWithoutEnoughToSay() {
        assertNull(MemoryManager.learnable(null, "담았어요", listOf("검색")))
        assertNull(MemoryManager.learnable("com.x", "담았어요", emptyList()))
        assertNull(MemoryManager.learnable("com.x", "", listOf("검색")))
        // A secret-looking summary is refused here too, not just in the user memory.
        assertNull(MemoryManager.learnable("com.bank", "비밀번호 1234를 입력했어요", listOf("입력")))
    }

    @Test
    fun learnStoresUnderTheApp() = runTest {
        val store = FakeStore()
        MemoryManager.learn(store, "com.coupang.mobile", "장바구니에 담았어요.", listOf("검색", "담기"))
        assertEquals(1, store.rows.size)
        assertEquals(MemoryScope.APP, store.rows[0].scope)
        assertEquals("com.coupang.mobile", store.rows[0].packageName)
        assertEquals(MemorySource.LEARNED, store.rows[0].source)
    }

    private class FakeStore : AgentMemoryStore {
        val rows = mutableListOf<AgentMemory>()
        private var id = 1L

        override fun observeAgent(): Flow<List<AgentMemory>> = flowOf(rows.toList())

        override suspend fun allAgent(): List<AgentMemory> = rows.toList()

        override suspend fun addAgent(scope: MemoryScope, packageName: String?, content: String, source: MemorySource): Long {
            val memory = AgentMemory(id++, scope, packageName, content, source, 0, 1, 1)
            rows += memory
            return memory.id
        }

        override suspend fun updateAgent(id: Long, content: String): Boolean = false
        override suspend fun deleteAgent(id: Long): Boolean = false
        override suspend fun deleteAllAgent() {
            rows.clear()
        }

        override suspend fun touchedAgent(ids: List<Long>) = Unit
    }
}
