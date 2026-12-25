package com.epubpro.feature.reader

import androidx.annotation.StringRes
import kotlin.math.roundToInt

/** Số ký tự trung bình của một từ tiếng Việt, kể cả khoảng trắng theo sau. */
private const val CHARACTERS_PER_WORD = 4.4f
private const val WORDS_PER_MINUTE_STEP = 25
private val WORDS_PER_MINUTE_RANGE = 75..900

/**
 * Trạng thái tự cuộn của Reader. Khi đọc kiểu lật ngang thì tự cuộn nghĩa là tự lật trang, dùng chung một tốc độ.
 *
 * @property isOn `true` từ lúc người đọc bật cho tới khi tắt hoặc đọc hết sách.
 * @property isPaused `true` khi người đọc bấm tạm dừng hoặc vừa rời Reader, chờ bấm tiếp tục.
 * @property wordsPerMinute Tốc độ, tính bằng từ mỗi phút.
 * @property messageRes Lời nhắn cần hiện một lần, `null` khi không có.
 */
data class AutoScrollState(
    val isOn: Boolean = false,
    val isPaused: Boolean = false,
    val wordsPerMinute: Int = WORDS_PER_MINUTE_RANGE.first,
    @StringRes val messageRes: Int? = null
) {
    /** Tốc độ tính bằng ký tự mỗi phút, đơn vị mà trang đọc và phần ước lượng thời gian dùng. */
    val charactersPerMinute: Int get() = (wordsPerMinute * CHARACTERS_PER_WORD).roundToInt()

    /** `false` khi đã chậm nhất. */
    val canSlowDown: Boolean get() = wordsPerMinute > WORDS_PER_MINUTE_RANGE.first

    /** `false` khi đã nhanh nhất. */
    val canSpeedUp: Boolean get() = wordsPerMinute < WORDS_PER_MINUTE_RANGE.last

    /**
     * Đổi tốc độ theo nấc, không vượt quá khoảng cho phép.
     *
     * @param steps Số nấc: dương là nhanh hơn, âm là chậm hơn.
     * @return Trạng thái với tốc độ mới.
     */
    fun changeSpeed(steps: Int): AutoScrollState =
        copy(wordsPerMinute = (wordsPerMinute + steps * WORDS_PER_MINUTE_STEP).coerceIn(WORDS_PER_MINUTE_RANGE))
}

/**
 * Chọn tốc độ lúc bật tự cuộn: tốc độ người đọc đặt lần trước, hoặc tốc độ đọc đã học được nếu mới dùng lần đầu.
 *
 * @param savedWordsPerMinute Tốc độ đã lưu, `0` khi chưa có.
 * @param readingPace Tốc độ đọc đã học được, tính bằng ký tự mỗi phút.
 * @return Từ mỗi phút, luôn nằm trong khoảng cho phép.
 */
internal fun startingWordsPerMinute(savedWordsPerMinute: Int, readingPace: Float): Int {
    if (savedWordsPerMinute > 0) return savedWordsPerMinute.coerceIn(WORDS_PER_MINUTE_RANGE)
    val steps = (readingPace / CHARACTERS_PER_WORD / WORDS_PER_MINUTE_STEP).roundToInt()
    return (steps * WORDS_PER_MINUTE_STEP).coerceIn(WORDS_PER_MINUTE_RANGE)
}
