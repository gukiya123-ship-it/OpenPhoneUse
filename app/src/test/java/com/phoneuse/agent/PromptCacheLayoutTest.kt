package com.phoneuse.agent

import com.phoneuse.model.InputItem
import com.phoneuse.model.Usage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/**
 * The cache layout: the fixed notes of a run go at the very end of its input and stay there, so the prefix the model
 * has already seen keeps its bytes, and the run's cache use is measured rather than guessed.
 */
class PromptCacheLayoutTest {
    @Test fun theTailIsOneOrderedBlockWithTheBlankPartsLeftOut() {
        val tail = PromptCacheLayout.tail("[Direct route] Wi-Fi: android.settings.WIFI_SETTINGS", null, "  ", "[Now] 09:41")!!
        assertEquals("[Direct route] Wi-Fi: android.settings.WIFI_SETTINGS\n\n[Now] 09:41", tail)
        assertNull(PromptCacheLayout.tail(null, " "))
    }

    @Test fun aNoteIsAppendedAtTheVeryEndAndNeverRewritesWhatIsBefore() {
        val input = mutableListOf<InputItem>(InputItem.UserText("엄마 선물 찾아줘"), InputItem.AssistantText("네"))
        val before = input.toList()
        PromptCacheLayout.append(input, "[Harness plan] 1. 검색")
        PromptCacheLayout.append(input, "   ")
        assertEquals(3, input.size)
        assertEquals(InputItem.DeveloperText("[Harness plan] 1. 검색"), input.last())
        assertTrue(PromptCacheLayout.prefixKept(before, input))
    }

    @Test fun thePrefixCheckSeesAnEditedItem() {
        val before = listOf(InputItem.UserText("a"), InputItem.UserText("b"))
        assertTrue(PromptCacheLayout.prefixKept(before, before + InputItem.UserText("c")))
        assertFalse(PromptCacheLayout.prefixKept(before, listOf(InputItem.UserText("a"), InputItem.UserText("B"))))
        assertFalse(PromptCacheLayout.prefixKept(before, listOf(InputItem.UserText("a"))))
    }

    @Test fun theNowNoteCarriesTheDateAndZone() {
        val note = PromptCacheLayout.nowNote(0L, ZoneId.of("Asia/Seoul"))
        assertTrue(note, note.startsWith("[Now] Thursday 1970-01-01 09:00 (Asia/Seoul)"))
    }

    @Test fun theTrackerReportsTheCachedShareOfTheRun() {
        val tracker = PromptCacheLayout.CacheTracker()
        tracker.add(Usage(10_000, 200, 7_500))
        tracker.add(Usage(2_000, 100, 1_500))
        tracker.add(null)
        assertEquals(2, tracker.calls)
        assertEquals(12_000, tracker.inputTokens)
        assertEquals(9_000, tracker.cachedTokens)
        assertEquals(75, tracker.hitPercent)
        assertEquals("prompt cache 75% (9000 of 12000 input tokens over 2 calls)", tracker.line())
    }

    @Test fun aProviderWithoutTokenCountsSaysNothing() {
        val tracker = PromptCacheLayout.CacheTracker()
        tracker.add(Usage(0, 0, 0))
        assertEquals(-1, tracker.hitPercent)
        assertNull(tracker.line())
    }

    @Test fun aCacheCountLargerThanTheInputIsNotCountedTwice() {
        val tracker = PromptCacheLayout.CacheTracker()
        tracker.add(Usage(100, 10, 500))
        assertEquals(100, tracker.cachedTokens)
        assertEquals(100, tracker.hitPercent)
    }
}
