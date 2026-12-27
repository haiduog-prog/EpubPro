package com.epubpro.feature.reader.ask

import com.epubpro.domain.model.ReadRange

/**
 * Trang đang hiện trên màn đọc.
 *
 * @property chapterIndex Vị trí chương.
 * @property page Số trang trong chương, tính từ 1.
 * @property totalPages Tổng số trang của chương, `0` khi chưa đo.
 * @property position Đầu trang, theo [ReadRange.position].
 */
internal data class ShownPage(val chapterIndex: Int, val page: Int, val totalPages: Int, val position: Double)

/**
 * Biết trang nào đã được đọc bằng cách theo dõi việc lật trang.
 *
 * Một trang chỉ được tính khi người đọc ở lại ít nhất [MIN_DWELL_MS] rồi sang đúng trang kế. Nhảy bằng mục lục, tìm
 * kiếm, thanh kéo hay lật lướt thì không tính, nên các chương bị nhảy qua vẫn là chưa đọc.
 */
internal class PageReadTracker {
    private var shown: ShownPage? = null
    private var shownSinceMs = 0L

    /**
     * Ghi nhận trang đang hiện.
     *
     * @param page Trang mới.
     * @param nowMs Thời điểm hiện tại.
     * @return Chương và khoảng vừa đọc xong, hoặc `null` khi chưa có gì để ghi.
     */
    fun onPage(page: ShownPage, nowMs: Long): Pair<Int, ReadRange>? {
        if (page.totalPages <= 0) return null
        val previous = shown
        if (previous != null && previous.chapterIndex == page.chapterIndex && previous.page == page.page &&
            previous.totalPages == page.totalPages
        ) {
            return null
        }
        val stayed = nowMs - shownSinceMs >= MIN_DWELL_MS
        shown = page
        shownSinceMs = nowMs
        if (previous == null || !stayed) return null
        val end = when {
            previous.chapterIndex == page.chapterIndex && previous.totalPages == page.totalPages &&
                page.page == previous.page + 1 -> page.position
            page.chapterIndex == previous.chapterIndex + 1 && previous.page >= previous.totalPages && page.page == 1 ->
                ReadRange.CHAPTER_END
            else -> return null
        }
        return (previous.chapterIndex to ReadRange(previous.position, end)).takeIf { end > previous.position }
    }

    private companion object {
        /** Ở lại ngắn hơn thế này là lướt qua, chưa phải đọc. */
        const val MIN_DWELL_MS = 1_500L
    }
}
