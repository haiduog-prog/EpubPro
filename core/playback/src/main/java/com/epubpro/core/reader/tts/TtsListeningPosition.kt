package com.epubpro.core.reader.tts

import com.epubpro.domain.model.TtsChunk
import java.util.Locale

/**
 * Chỗ đang nghe trong sách, tính tới đầu câu đang đọc.
 *
 * @property bookId ID sách đang nghe.
 * @property chapterIndex Chỉ số chương EPUB (0-based).
 * @property paragraphIndex Chỉ số đoạn EPUB/TTS, cùng cách đánh số với Reader.
 * @property paragraphFraction Phần của đoạn đã đọc xong (`0f..1f`).
 * @property chapterFraction Phần của chương đã đọc xong, luôn nhỏ hơn `1f`.
 */
data class TtsListeningPosition(
    val bookId: String,
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val paragraphFraction: Float,
    val chapterFraction: Float
) {
    /**
     * Đổi sang locator mà Reader dùng để mở lại đúng chỗ.
     *
     * @return Chuỗi `epubpro:paragraph:N`, kèm `@F` khi đang ở giữa đoạn.
     */
    fun toLocator(): String {
        val base = "epubpro:paragraph:$paragraphIndex"
        return if (paragraphFraction > MIN_LOCATOR_FRACTION) {
            base + String.format(Locale.US, "@%.4f", paragraphFraction)
        } else {
            base
        }
    }

    /**
     * Tính tiến độ cả sách tại chỗ đang nghe.
     *
     * @param totalChapters Tổng số chương của sách.
     * @return Tiến độ `0f..1f`; chỉ gần chạm `1f` khi đang ở cuối chương cuối, vì sách chỉ xong khi đã đọc hết.
     */
    fun bookProgress(totalChapters: Int): Float {
        if (totalChapters <= 0) return 0f
        val chapter = chapterIndex.coerceIn(0, totalChapters - 1)
        return ((chapter + chapterFraction) / totalChapters).coerceIn(0f, 1f)
    }

    companion object {
        /** Cùng ngưỡng với JS của Reader: phần đoạn nhỏ hơn mức này coi như đầu đoạn. */
        private const val MIN_LOCATOR_FRACTION = 0.0005f

        /**
         * Tính chỗ đang nghe từ danh sách câu của chương, quy đổi theo độ dài chữ.
         *
         * @param bookId ID sách đang nghe.
         * @param chapterIndex Chỉ số chương EPUB (0-based).
         * @param chunks Các câu của chương theo thứ tự đọc.
         * @param currentIndex Chỉ số câu đang đọc trong [chunks].
         * @return Chỗ đang nghe, hoặc `null` nếu chưa có sách hoặc [currentIndex] nằm ngoài danh sách.
         */
        fun of(
            bookId: String,
            chapterIndex: Int,
            chunks: List<TtsChunk>,
            currentIndex: Int
        ): TtsListeningPosition? {
            val current = chunks.getOrNull(currentIndex) ?: return null
            if (bookId.isBlank()) return null

            var chapterTotal = 0L
            var chapterBefore = 0L
            var paragraphTotal = 0L
            var paragraphBefore = 0L
            chunks.forEachIndexed { index, chunk ->
                val length = chunk.text.length
                chapterTotal += length
                if (index < currentIndex) chapterBefore += length
                if (chunk.paragraphIndex == current.paragraphIndex) {
                    paragraphTotal += length
                    if (index < currentIndex) paragraphBefore += length
                }
            }
            return TtsListeningPosition(
                bookId = bookId,
                chapterIndex = chapterIndex,
                paragraphIndex = current.paragraphIndex.coerceAtLeast(0),
                paragraphFraction = fractionOf(paragraphBefore, paragraphTotal),
                chapterFraction = fractionOf(chapterBefore, chapterTotal)
            )
        }

        /**
         * Chia hai độ dài chữ, an toàn khi tổng bằng 0.
         *
         * @param before Số ký tự đứng trước.
         * @param total Tổng số ký tự.
         * @return Tỷ lệ `0f..1f`; `0f` khi [total] bằng 0.
         */
        private fun fractionOf(before: Long, total: Long): Float =
            if (total <= 0L) 0f else (before.toFloat() / total).coerceIn(0f, 1f)
    }
}
