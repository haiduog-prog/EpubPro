package com.epubpro.core.reader.tts

import com.epubpro.domain.model.SleepTimerOption
import com.epubpro.domain.model.SleepTimerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Hẹn giờ tắt giọng đọc. Hết giờ thì để đọc nốt câu dở rồi mới dừng, không ngắt giữa chừng.
 *
 * Không an toàn đa luồng: mọi lời gọi và [scope] phải cùng nằm trên main thread như [TtsService].
 *
 * @param scope Scope sống cùng service.
 * @param elapsedRealtimeMs Đồng hồ không bị ảnh hưởng khi người dùng đổi giờ máy.
 * @param isSpeaking Cho biết có đang đọc dở một câu không.
 * @param onTimeUp Dừng phiên nghe; bên nhận phải gọi [reset].
 */
internal class TtsSleepTimer(
    private val scope: CoroutineScope,
    private val elapsedRealtimeMs: () -> Long,
    private val isSpeaking: () -> Boolean,
    private val onTimeUp: () -> Unit
) {
    private val _state = MutableStateFlow(SleepTimerState())
    private var job: Job? = null

    /** Lựa chọn và thời gian còn lại để hiện lên màn hình. */
    val state: StateFlow<SleepTimerState> = _state.asStateFlow()

    /** `true` nếu phiên nghe phải dừng thay vì tự sang chương kế. */
    val stopsAtChapterEnd: Boolean get() = _state.value.option == SleepTimerOption.END_OF_CHAPTER

    /** `true` nếu đã hết giờ, chỉ còn chờ đọc xong câu hiện tại. */
    val stopsAfterSentence: Boolean get() = _state.value.isFinishingSentence

    /**
     * Đặt hẹn giờ mới thay cho hẹn giờ cũ. Chọn lại cùng số phút thì đếm lại từ đầu.
     *
     * @param option Lựa chọn của người dùng.
     */
    fun set(option: SleepTimerOption) {
        job?.cancel()
        job = null
        _state.value = SleepTimerState(option, option.minutes * SECONDS_PER_MINUTE)
        if (option.minutes > 0) job = scope.launch { countDown(option) }
    }

    /** Bỏ hẹn giờ. */
    fun reset() = set(SleepTimerOption.OFF)

    /**
     * Đếm tới hết giờ rồi chờ câu dở đọc xong; câu kẹt quá lâu thì vẫn dừng.
     *
     * @param option Lựa chọn đang đếm.
     */
    private suspend fun countDown(option: SleepTimerOption) {
        val deadlineMs = elapsedRealtimeMs() + option.minutes * SECONDS_PER_MINUTE * 1_000L
        while (true) {
            val remainingMs = deadlineMs - elapsedRealtimeMs()
            if (remainingMs <= 0) break
            _state.value = SleepTimerState(option, ((remainingMs + 999) / 1_000).toInt())
            // Thức dậy đúng lúc số giây đổi, để đồng hồ trên màn không nhảy cóc.
            delay((remainingMs - 1) % 1_000 + 1)
        }
        _state.value = SleepTimerState(option, isFinishingSentence = true)
        if (isSpeaking()) delay(MAX_SENTENCE_WAIT_MS)
        onTimeUp()
    }

    private companion object {
        const val SECONDS_PER_MINUTE = 60
        const val MAX_SENTENCE_WAIT_MS = 45_000L
    }
}
