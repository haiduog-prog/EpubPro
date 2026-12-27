package com.epubpro.feature.reader.ask

import com.epubpro.domain.model.ReadRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Kiểm thử việc nhận ra trang đã đọc. */
class PageReadTrackerTest {
    private val tracker = PageReadTracker()
    private var now = 0L

    /**
     * Hiện một trang sau khi ở lại trang trước.
     *
     * @param chapter Chương.
     * @param page Trang.
     * @param position Đầu trang.
     * @param stayMs Thời gian đã ở trang trước.
     * @param total Số trang của chương.
     * @return Phần vừa đọc xong.
     */
    private fun show(chapter: Int, page: Int, position: Double, stayMs: Long = 9_000, total: Int = 3) =
        tracker.onPage(ShownPage(chapter, page, total, position), (now + stayMs).also { now = it })

    @Test
    fun `turning pages in order marks each page left behind`() {
        assertNull(show(0, 1, 0.0))
        assertEquals(0 to ReadRange(0.0, 4.5), show(0, 2, 4.5))
        assertEquals(0 to ReadRange(4.5, 9.0), show(0, 3, 9.0))
        assertEquals(0 to ReadRange(9.0, ReadRange.CHAPTER_END), show(1, 1, 0.0))
    }

    @Test
    fun `jumping, going back and flicking through mark nothing`() {
        show(0, 1, 0.0)
        assertNull("nhảy chương từ giữa chương", show(1, 1, 0.0))
        assertNull("kéo thanh trang", show(1, 3, 9.0))
        assertNull("lùi", show(1, 2, 4.0))
        assertNull("lật lướt", show(1, 3, 9.0, stayMs = 300))
        assertNull("bỏ qua nhiều chương", show(5, 1, 0.0))
    }

    @Test
    fun `a new font size starts over without marking`() {
        show(0, 1, 0.0)
        assertNull(show(0, 2, 2.0, total = 7))
        assertEquals(0 to ReadRange(2.0, 3.0), show(0, 3, 3.0, total = 7))
    }

    @Test
    fun `an unmeasured chapter is ignored`() {
        show(0, 3, 9.0)
        assertNull(show(1, 1, 0.0, total = 0))
        assertEquals(0 to ReadRange(9.0, ReadRange.CHAPTER_END), show(1, 1, 0.0))
    }
}
