package com.epubpro.domain.model

/**
 * Một khoảng chữ đã đọc hoặc đã nghe trong chương, tính bằng số thứ tự đoạn cộng phần đoạn (`12.5` là giữa đoạn 12).
 *
 * @property start Đầu khoảng.
 * @property end Ngay sau cuối khoảng; [CHAPTER_END] khi đã tới hết chương.
 */
data class ReadRange(val start: Double, val end: Double) {
    /** `true` khi khoảng gồm cả chương. */
    val isWholeChapter: Boolean get() = start <= 0.0 && end >= CHAPTER_END

    companion object {
        /** Mốc hết chương, lớn hơn mọi số đoạn. */
        const val CHAPTER_END = 1e9

        /** Cả chương. */
        val WHOLE_CHAPTER = ReadRange(0.0, CHAPTER_END)

        /**
         * Đổi vị trí trong chương sang một số để so sánh.
         *
         * @param paragraphIndex Số thứ tự đoạn, đếm từ 0.
         * @param fraction Phần đoạn đứng trước vị trí (`0..1`).
         * @return Vị trí dạng số.
         */
        fun position(paragraphIndex: Int, fraction: Float): Double = paragraphIndex + fraction.coerceIn(0f, 1f).toDouble()
    }
}

/**
 * Phần đã đọc của một chương.
 *
 * @property chapterIndex Vị trí chương trong sách.
 * @property chapterTitle Tên chương lúc ghi, để nhận ra chương đã bị đổi chỗ; rỗng khi không rõ.
 * @property ranges Các khoảng rời nhau theo thứ tự tăng dần.
 */
data class ReadChapter(val chapterIndex: Int, val chapterTitle: String, val ranges: List<ReadRange>) {
    /** `true` khi đã đọc trọn chương. */
    val isWhole: Boolean get() = ranges.any { it.isWholeChapter }

    /**
     * Cho biết một đoạn chữ đã nằm trọn trong phần đã đọc hay chưa.
     *
     * @param start Đầu đoạn chữ, theo [ReadRange.position].
     * @param end Cuối đoạn chữ.
     * @return `true` khi đã đọc hết đoạn chữ đó.
     */
    fun covers(start: Double, end: Double): Boolean =
        ranges.any { it.start <= start + TOLERANCE && it.end >= end - TOLERANCE }

    /**
     * Gộp phần đã đọc của cùng chương này từ nơi khác, như bản sao lưu.
     *
     * @param other Phần đã đọc ở nơi khác.
     * @return Chương chứa cả hai phần, hoặc `null` khi hai bên khác tên nên là hai chương khác nhau.
     */
    fun joinedWith(other: ReadChapter): ReadChapter? {
        if (chapterTitle.isNotEmpty() && other.chapterTitle.isNotEmpty() && chapterTitle != other.chapterTitle) return null
        return copy(
            chapterTitle = chapterTitle.ifEmpty { other.chapterTitle },
            ranges = other.ranges.fold(ranges, ::merge)
        )
    }

    companion object {
        /** Sai số làm tròn khi trang đo vị trí. */
        private const val TOLERANCE = 0.0005

        /**
         * Thêm một khoảng và gộp các khoảng chạm nhau.
         *
         * @param ranges Các khoảng đang có.
         * @param added Khoảng mới; rỗng hoặc ngược thì bị bỏ qua.
         * @return Các khoảng rời nhau theo thứ tự tăng dần.
         */
        fun merge(ranges: List<ReadRange>, added: ReadRange): List<ReadRange> {
            if (added.end <= added.start) return ranges
            val merged = ArrayList<ReadRange>()
            (ranges + added).sortedBy { it.start }.forEach { range ->
                val last = merged.lastOrNull()
                if (last != null && range.start <= last.end + TOLERANCE) {
                    merged[merged.lastIndex] = last.copy(end = maxOf(last.end, range.end))
                } else {
                    merged += range
                }
            }
            return merged
        }
    }
}
