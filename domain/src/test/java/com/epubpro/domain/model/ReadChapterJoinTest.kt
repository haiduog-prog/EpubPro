package com.epubpro.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Kiểm tra việc gộp phần đã đọc của một chương từ hai nơi. */
class ReadChapterJoinTest {
    @Test
    fun `gaps between two places stay unread`() {
        val here = ReadChapter(3, "", listOf(ReadRange(0.0, 2.0)))
        val there = ReadChapter(3, "Chương 4", listOf(ReadRange(1.0, 3.0), ReadRange(8.0, 9.0)))

        assertEquals(
            ReadChapter(3, "Chương 4", listOf(ReadRange(0.0, 3.0), ReadRange(8.0, 9.0))),
            here.joinedWith(there)
        )
    }

    @Test
    fun `a chapter with another title is not joined`() {
        val here = ReadChapter(3, "Chương 4", listOf(ReadRange(0.0, 2.0)))
        assertNull(here.joinedWith(here.copy(chapterTitle = "Ngoại truyện")))
    }
}
