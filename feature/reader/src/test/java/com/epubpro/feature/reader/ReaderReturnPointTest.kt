package com.epubpro.feature.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ReaderReturnPointTest {

    private val reading = ReaderUiState(
        currentChapterIndex = 10,
        firstVisibleParagraphIndex = 7,
        firstVisibleParagraphFraction = 0.5f
    )

    /**
     * Mô phỏng một lần nhảy: đặt chỗ quay về rồi sang chương đích.
     *
     * @param target Chương đích.
     * @param isFromSearch `true` nếu nhảy bằng tìm kiếm.
     * @return Trạng thái sau khi nhảy.
     */
    private fun ReaderUiState.jump(target: Int, isFromSearch: Boolean) = copy(
        returnPoint = returnPointForJump(target, isFromSearch),
        currentChapterIndex = target,
        firstVisibleParagraphIndex = 0,
        firstVisibleParagraphFraction = 0f
    )

    @Test
    fun `browsing search results keeps the original reading place`() {
        val point = reading.jump(3, isFromSearch = true).jump(90, isFromSearch = true).activeReturnPoint

        assertEquals(10, point?.chapterIndex)
        assertEquals(7, point?.paragraphIndex)
        assertEquals(0.5f, point?.paragraphFraction)
    }

    @Test
    fun `picking a chapter from the table of contents moves the reading place`() {
        val point = reading.jump(50, isFromSearch = false).jump(77, isFromSearch = true).activeReturnPoint

        assertEquals(50, point?.chapterIndex)
    }

    @Test
    fun `reading on past the jump target drops the offer to return`() {
        val jumped = reading.jump(50, isFromSearch = false)

        assertNotNull(jumped.copy(currentChapterIndex = 51).activeReturnPoint)
        assertNull(jumped.copy(currentChapterIndex = 52).activeReturnPoint)
    }
}
