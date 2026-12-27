package com.epubpro.core.reader.tts

import com.epubpro.domain.model.SleepTimerOption
import com.epubpro.domain.model.SleepTimerState

/** Bắt đầu nhỏ dần khi còn chừng này. */
private const val FADE_SECONDS = 30f

/** Mức nhỏ nhất: vẫn nghe được nếu còn thức, để không tưởng máy hỏng. */
private const val FLOOR = 0.15f

/**
 * Tính độ to của giọng đọc khi hẹn giờ sắp hết, để tiếng nhỏ dần thay vì tắt đột ngột.
 *
 * @param timer Hẹn giờ đang chạy.
 * @param chapterRemainingMs Thời gian ước tính còn lại của chương đang nghe, dùng khi hẹn theo chương.
 * @return `1f` khi chưa sắp hết giờ hoặc không hẹn, nhỏ dần tới [FLOOR].
 */
internal fun sleepFadeGain(timer: SleepTimerState, chapterRemainingMs: Long): Float {
    val remainingSeconds = when {
        timer.option == SleepTimerOption.OFF -> return 1f
        timer.option == SleepTimerOption.END_OF_CHAPTER ->
            if (timer.remainingChapters > 1) return 1f else chapterRemainingMs / 1_000f
        timer.isFinishingSentence -> 0f
        else -> timer.remainingSeconds.toFloat()
    }
    return FLOOR + (1f - FLOOR) * (remainingSeconds / FADE_SECONDS).coerceIn(0f, 1f)
}
