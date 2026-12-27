package com.epubpro.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm thử chỗ nghe dở và cách tính chỗ nghe tiếp. */
class ListeningPlaceTest {

    /**
     * Tạo chỗ nghe ở chương 5 (đếm từ 0).
     *
     * @param progress Tiến độ cả sách.
     * @return Chỗ nghe.
     */
    private fun placeAt(progress: Float) =
        ListeningPlace("book", BookPoint(5, 12, 0.5f), progress, totalChapters = 6, updatedAt = 1L)

    @Test
    fun `locator keeps the fraction with a dot whatever the phone language is`() {
        assertEquals("epubpro:paragraph:12@0.5000", BookPoint(5, 12, 0.5f).toLocator())
        assertEquals("epubpro:paragraph:12", BookPoint(5, 12, 0.0001f).toLocator())
    }

    @Test
    fun `nearby paragraphs of the same chapter are the same place`() {
        val point = BookPoint(5, 12)
        assertFalse(point.isAwayFrom(5, 8))
        assertTrue(point.isAwayFrom(5, 7))
        assertTrue(point.isAwayFrom(4, 12))
    }

    @Test
    fun `finished book resumes at the first new chapter only`() {
        assertEquals(BookPoint(5, 12, 0.5f), placeAt(0.9f).resumePoint(6))
        assertNull(placeAt(1f).resumePoint(6))
        assertEquals(BookPoint(6, 0), placeAt(1f).resumePoint(8))
        // File sách bị thay bằng bản ít chương hơn.
        assertNull(placeAt(0.9f).resumePoint(3))
    }
}
