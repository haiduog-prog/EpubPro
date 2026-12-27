package com.epubpro.domain.model

/**
 * Phiên nghe đang mở, để các màn không nối trực tiếp với dịch vụ đọc biết đang nghe gì.
 *
 * @property bookId Sách đang nghe; truyện online chưa tải về dùng ID của [OnlineBookId].
 * @property chapterIndex Chương đang nghe, `null` khi không rõ (ví dụ lỗi trước lúc bắt đầu).
 * @property playerState Trạng thái phát hiện tại.
 */
data class NowListening(
    val bookId: String,
    val chapterIndex: Int?,
    val playerState: TtsPlayerState
) {
    /** `true` khi giọng đọc đang phát hoặc sắp phát, kể cả lúc đang nạp chương. */
    val isSpeaking: Boolean
        get() = when (playerState) {
            TtsPlayerState.Loading, is TtsPlayerState.Preparing, is TtsPlayerState.Playing -> true
            else -> false
        }
}

/**
 * Tính phiên nghe mới từ trạng thái phát vừa nhận.
 *
 * Trạng thái đang chuyển chương không kèm ID sách và trạng thái lỗi không kèm chương, nên phần thiếu lấy theo
 * phiên ngay trước đó; nhờ vậy thanh đang nghe không chớp tắt mỗi lần sang chương.
 *
 * @receiver Phiên nghe trước đó, `null` nếu chưa có.
 * @param state Trạng thái phát mới của dịch vụ đọc.
 * @return Phiên nghe hiện tại, hoặc `null` khi không còn nghe gì.
 */
fun NowListening?.next(state: TtsPlayerState): NowListening? = when (state) {
    is TtsPlayerState.Preparing -> NowListening(state.bookId, state.chapterIndex, state)
    is TtsPlayerState.Playing -> NowListening(state.bookId, state.chapterIndex, state)
    is TtsPlayerState.Paused -> NowListening(state.bookId, state.chapterIndex, state)
    TtsPlayerState.Loading -> this?.copy(playerState = state)
    is TtsPlayerState.Error -> when {
        state.bookId.isBlank() -> null
        else -> NowListening(state.bookId, this?.takeIf { it.bookId == state.bookId }?.chapterIndex, state)
    }
    TtsPlayerState.Idle, is TtsPlayerState.Completed -> null
}
