package com.epubpro.feature.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm thử tốc độ tự cuộn. */
class AutoScrollTest {

    @Test
    fun `first use starts at the learned reading pace`() {
        assertEquals(250, startingWordsPerMinute(savedWordsPerMinute = 0, readingPace = 1_100f))
        assertEquals("làm tròn tới nấc gần nhất", 275, startingWordsPerMinute(0, 1_190f))
        assertEquals("chậm quá mức cho phép", 75, startingWordsPerMinute(0, 200f))
        assertEquals("nhanh quá mức cho phép", 900, startingWordsPerMinute(0, 4_000f))
    }

    @Test
    fun `later uses keep the speed the reader chose`() {
        assertEquals(400, startingWordsPerMinute(savedWordsPerMinute = 400, readingPace = 1_100f))
        assertEquals("giá trị hỏng từ bản sao lưu", 900, startingWordsPerMinute(5_000, 1_100f))
    }

    @Test
    fun `speed changes stay within limits`() {
        val state = AutoScrollState(isOn = true, wordsPerMinute = 100)
        assertEquals(125, state.changeSpeed(1).wordsPerMinute)
        val slowest = state.changeSpeed(-1)
        assertEquals(75, slowest.wordsPerMinute)
        assertFalse(slowest.canSlowDown)
        assertEquals(slowest, slowest.changeSpeed(-1))
        val fastest = state.changeSpeed(100)
        assertFalse(fastest.canSpeedUp)
        assertTrue(fastest.canSlowDown)
        assertTrue("đổi tốc độ không làm tắt", fastest.isOn)
    }

    @Test
    fun `speed converts to the unit the page uses`() {
        assertEquals(1_100, AutoScrollState(wordsPerMinute = 250).charactersPerMinute)
    }
}
