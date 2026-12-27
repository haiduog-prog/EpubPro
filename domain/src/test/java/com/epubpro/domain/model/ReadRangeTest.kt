package com.epubpro.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm thử việc gộp các khoảng đã đọc. */
class ReadRangeTest {
    @Test
    fun `touching ranges join, gaps stay`() {
        var ranges = emptyList<ReadRange>()
        listOf(ReadRange(5.0, 7.5), ReadRange(0.0, 2.0), ReadRange(7.5, 9.0), ReadRange(3.0, 3.0)).forEach {
            ranges = ReadChapter.merge(ranges, it)
        }

        assertEquals(listOf(ReadRange(0.0, 2.0), ReadRange(5.0, 9.0)), ranges)
        val chapter = ReadChapter(0, "", ranges)
        assertTrue(chapter.covers(5.0, 8.9))
        assertFalse(chapter.covers(1.0, 6.0))
        assertFalse(chapter.isWhole)
    }

    @Test
    fun `reading from the first page to the end is a whole chapter`() {
        val ranges = ReadChapter.merge(listOf(ReadRange(0.0, 4.2)), ReadRange(4.2, ReadRange.CHAPTER_END))

        assertTrue(ReadChapter(0, "", ranges).isWhole)
    }
}
