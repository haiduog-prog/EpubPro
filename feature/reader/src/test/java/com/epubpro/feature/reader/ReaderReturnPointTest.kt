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
     * @param isBrowsing `true` nếu đang xem lướt kết quả tìm kiếm hoặc chỗ đã lưu.
     * @return Trạng thái sau khi nhảy.
     */
    private fun ReaderUiState.jump(target: Int, isBrowsing: Boolean) = copy(
        returnPoint = returnPointForJump(target, isBrowsing),
        currentChapterIndex = target,
        firstVisibleParagraphIndex = 0,
        firstVisibleParagraphFraction = 0f
    )

    @Test
    fun `browsing search results keeps the original reading place`() {
        val point = reading.jump(3, isBrowsing = true).jump(90, isBrowsing = true).activeReturnPoint

        assertEquals(10, point?.chapterIndex)
        assertEquals(7, point?.paragraphIndex)
        assertEquals(0.5f, point?.paragraphFraction)
    }

    @Test
    fun `picking a chapter from the table of contents moves the reading place`() {
        val point = reading.jump(50, isBrowsing = false).jump(77, isBrowsing = true).activeReturnPoint

        assertEquals(50, point?.chapterIndex)
    }

    /** Kéo thanh trang rồi kéo thêm để chỉnh: vẫn quay về trang đọc ban đầu. */
    @Test
    fun `fine tuning the page slider keeps the original reading place`() {
        val start = reading.copy(currentPageInChapter = 3)
        val dragged = start.copy(
            returnPoint = start.returnPointForPageJump(8),
            currentPageInChapter = 8,
            firstVisibleParagraphIndex = 20
        )

        assertEquals(7, dragged.returnPointForPageJump(9).paragraphIndex)
    }

    /** Đã đọc tiếp ở chỗ mới rồi mới kéo lần nữa: quay về chỗ vừa đọc, không về chỗ cũ. */
    @Test
    fun `dragging after reading on returns to the latest place`() {
        val start = reading.copy(currentPageInChapter = 3)
        val readOn = start.copy(
            returnPoint = start.returnPointForPageJump(8),
            currentPageInChapter = 9,
            firstVisibleParagraphIndex = 22
        )

        assertEquals(22, readOn.returnPointForPageJump(2).paragraphIndex)
    }

    /** Mở chương từ mục lục rồi kéo ngay tới trang cần tìm: quay về chương đang đọc trước đó. */
    @Test
    fun `dragging right after a chapter jump keeps the original chapter`() {
        val jumped = reading.jump(50, isBrowsing = false).copy(currentPageInChapter = 1)

        assertEquals(10, jumped.returnPointForPageJump(6).chapterIndex)
    }

    @Test
    fun `reading on past the jump target drops the offer to return`() {
        val jumped = reading.jump(50, isBrowsing = false)

        assertNotNull(jumped.copy(currentChapterIndex = 51).activeReturnPoint)
        assertNull(jumped.copy(currentChapterIndex = 52).activeReturnPoint)
    }

    /** Dấu trang và đoạn tô màu hiện theo thứ tự trong sách, không theo lúc lưu. */
    @Test
    fun `saved places follow the order of the book`() {
        val places = listOf(
            2 to "epubpro:paragraph:3",
            1 to "epubpro:paragraph:12",
            1 to "epubpro:paragraph:4@0.6",
            1 to "epubpro:paragraph:4@0.2"
        )

        assertEquals(
            listOf(places[3], places[2], places[1], places[0]),
            places.sortedByPlace({ it.first }, { it.second })
        )
    }
}
