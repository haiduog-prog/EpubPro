package com.epubpro.domain.model

import java.util.Locale
import kotlin.math.abs

/**
 * Một điểm trong sách, tính bằng đoạn và phần đoạn đã qua.
 *
 * @property chapterIndex Chỉ số chương, đếm từ 0.
 * @property paragraphIndex Chỉ số đoạn trong chương, cùng cách đánh số với màn đọc.
 * @property paragraphFraction Phần của đoạn đã qua (`0f..1f`).
 * @property sentenceKey Dấu vết của câu ở chỗ đó ([SentenceKey]), `null` khi không rõ; dùng khi số đoạn không còn khớp.
 */
data class BookPoint(
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val paragraphFraction: Float = 0f,
    val sentenceKey: String? = null
) {
    /**
     * Đổi sang vị trí mà màn đọc EPUB dùng để mở lại đúng chỗ.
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
     * Cho biết điểm này có cách xa một chỗ khác đến mức nên mời người dùng chuyển tới hay không.
     *
     * @param chapterIndex Chương của chỗ kia.
     * @param paragraphIndex Đoạn của chỗ kia.
     * @return `true` khi khác chương hoặc cách nhau nhiều đoạn.
     */
    fun isAwayFrom(chapterIndex: Int, paragraphIndex: Int): Boolean =
        this.chapterIndex != chapterIndex || abs(this.paragraphIndex - paragraphIndex) >= MIN_PARAGRAPH_DISTANCE

    private companion object {
        const val MIN_PARAGRAPH_DISTANCE = 5

        /** Cùng ngưỡng với JS của màn đọc: phần đoạn nhỏ hơn mức này coi như đầu đoạn. */
        const val MIN_LOCATOR_FRACTION = 0.0005f
    }
}

/**
 * Chỗ nghe dở của một cuốn sách, lưu riêng với chỗ đọc để nghe không làm mất trang đang đọc.
 *
 * @property bookId ID sách, hoặc ID của [OnlineBookId] với truyện online chưa tải về.
 * @property point Chỗ nghe dở.
 * @property bookProgress Tiến độ cả sách tại chỗ đó (`0f..1f`); `1f` là đã nghe hết.
 * @property totalChapters Tổng số chương lúc lưu, `0` khi không rõ.
 * @property updatedAt Thời điểm lưu (epoch ms).
 * @property sleepTimerStart Chỗ đang nghe lúc bật hẹn giờ, chỉ có khi lần nghe trước dừng vì hết giờ hẹn. Người nghe
 *   có thể đã ngủ từ đó nên được mời nghe lại.
 */
data class ListeningPlace(
    val bookId: String,
    val point: BookPoint,
    val bookProgress: Float,
    val totalChapters: Int,
    val updatedAt: Long,
    val sleepTimerStart: BookPoint? = null
) {
    /** `true` khi đã nghe hết sách. */
    val isFinished: Boolean get() = bookProgress >= 1f

    /**
     * Tính chỗ để nghe tiếp theo số chương sách đang có.
     *
     * @param currentTotalChapters Số chương hiện tại của sách.
     * @return Chỗ nghe dở; sách đã nghe hết mà có thêm chương thì là chương mới đầu tiên. `null` khi đã nghe hết hoặc
     *   chương đó không còn trong sách.
     */
    fun resumePoint(currentTotalChapters: Int): BookPoint? {
        val next = if (isFinished) BookPoint(point.chapterIndex + 1, paragraphIndex = 0) else point
        return next.takeIf { it.chapterIndex in 0 until currentTotalChapters }
    }
}
