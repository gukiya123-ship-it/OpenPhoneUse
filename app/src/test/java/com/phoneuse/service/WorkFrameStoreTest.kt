package com.phoneuse.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** v0.0.84: the frames and markers the split viewer / phone mini card draw from. */
class WorkFrameStoreTest {

    @Before
    fun clean() {
        WorkFrameStore.reset()
        WorkFrameStore.clock = { 1_000L }
    }

    private fun jpeg(n: Int) = ByteArray(n) { it.toByte() }

    @Test fun mainFramesGoToTheMainSlotAndKeepTheirDisplaySize() {
        WorkFrameStore.publishMain(jpeg(10), 1080, 2400)
        val f = WorkFrameStore.main.value!!
        assertEquals(1080, f.displayWidth)
        assertEquals(2400, f.displayHeight)
        assertEquals(WorkFrameSource.MAIN, f.source)
        assertEquals(1_000L, f.at)
        assertNull(WorkFrameStore.background.value)
        // Empty bytes are not a picture.
        WorkFrameStore.publishMain(ByteArray(0), 10, 10)
        assertEquals(1080, WorkFrameStore.main.value!!.displayWidth)
    }

    @Test fun newFramesReplaceTheOldOnes() {
        WorkFrameStore.publishMain(jpeg(10), 1080, 2400)
        val first = WorkFrameStore.main.value
        WorkFrameStore.clock = { 2_000L }
        WorkFrameStore.publishMain(jpeg(20), 1080, 2400)
        val second = WorkFrameStore.main.value!!
        assertTrue(first !== second)
        assertEquals(2_000L, second.at)
        assertEquals(20, second.jpeg.size)
    }

    @Test fun backgroundFramesHaveTheirOwnSlotAndSurviveTheClearOfMain() {
        WorkFrameStore.publishMain(jpeg(10), 1080, 2400)
        WorkFrameStore.publishBackground(jpeg(30), 720, 1600)
        assertEquals(WorkFrameSource.BACKGROUND, WorkFrameStore.background.value!!.source)
        assertEquals(720, WorkFrameStore.background.value!!.displayWidth)
        WorkFrameStore.clearMain()
        assertNull(WorkFrameStore.main.value)
        assertNotNull(WorkFrameStore.background.value)
        WorkFrameStore.clearBackground()
        assertNull(WorkFrameStore.background.value)
    }

    @Test fun theLastCompletedFrameStaysAfterTheTaskEnds() {
        WorkFrameStore.publishMain(jpeg(10), 1080, 2400)
        WorkFrameStore.markCompleted()
        assertNull(WorkFrameStore.main.value)
        assertEquals(10, WorkFrameStore.lastCompleted.value!!.jpeg.size)
        assertEquals(1080, WorkFrameStore.lastCompleted.value!!.displayWidth)
        // A next run's frames do not overwrite the completed preview until they end.
        WorkFrameStore.clock = { 5_000L }
        WorkFrameStore.publishMain(jpeg(12), 1080, 2400)
        assertEquals(10, WorkFrameStore.lastCompleted.value!!.jpeg.size)
        WorkFrameStore.markCompleted()
        assertEquals(12, WorkFrameStore.lastCompleted.value!!.jpeg.size)
    }

    @Test fun aTouchBecomesAPointMarkerAndAnElementBecomesARectMarker() {
        WorkFrameStore.clock = { 10_000L }
        WorkFrameStore.publishTouch(100, 200, null, null, false)
        val touch = WorkFrameStore.marker.value!!
        assertEquals(100f, touch.x, 0.01f)
        assertEquals(200f, touch.y, 0.01f)
        assertNull(touch.rect)
        assertNull(touch.x2)

        WorkFrameStore.publishAction(10, 20, 110, 80, "검색", "탭")
        val spot = WorkFrameStore.marker.value!!
        assertEquals(listOf(10f, 20f, 110f, 80f), spot.rect)
        assertEquals(60f, spot.x, 0.01f)
        assertEquals(50f, spot.y, 0.01f)
        assertEquals("검색", spot.label)
        assertEquals("탭", spot.verb)

        // An empty element outline is not a marker.
        val before = WorkFrameStore.marker.value
        WorkFrameStore.publishAction(10, 10, 10, 40, null, null)
        assertEquals(before, WorkFrameStore.marker.value)

        WorkFrameStore.clearMarker()
        assertNull(WorkFrameStore.marker.value)
    }

    @Test fun aSwipeKeepsItsEndPoint() {
        WorkFrameStore.publishTouch(10, 20, 30, 400, false)
        val m = WorkFrameStore.marker.value!!
        assertEquals(30f, m.x2)
        assertEquals(400f, m.y2)
    }

    @Test fun frameForPicksTheSlotForTheMode() {
        WorkFrameStore.publishMain(jpeg(5), 100, 200)
        WorkFrameStore.publishBackground(jpeg(9), 50, 90)
        assertEquals(100, WorkFrameStore.frameFor(background = false)!!.displayWidth)
        assertEquals(50, WorkFrameStore.frameFor(background = true)!!.displayWidth)
    }

    @Test fun theStreamPublishesIntoTheStoreAndKeepsTheLastCompletedFrame() {
        val text = listOf(
            java.io.File("src/main/java/com/phoneuse/service/TaskScreenStream.kt"),
            java.io.File("app/src/main/java/com/phoneuse/service/TaskScreenStream.kt"),
        ).first { it.isFile }.readText()
        assertTrue(text.contains("WorkFrameStore.publishMain(jpeg, size.first, size.second)"))
        assertTrue(text.contains("WorkFrameStore.markCompleted()"))
        assertTrue(text.contains("WorkFrameStore.clearMarker()"))
    }
}
