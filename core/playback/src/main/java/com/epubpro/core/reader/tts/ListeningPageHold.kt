package com.epubpro.core.reader.tts

/**
 * Phân biệt trang do giọng đọc lật với trang do người đọc tự lật, để nghe không kéo chỗ đọc đi theo.
 *
 * Trong lúc giọng đọc đang phát, mọi vị trí trang báo về đều bị giữ lại. Khi giọng dừng, trang vẫn nằm ở chỗ vừa nghe
 * nên tiếp tục bị giữ; người đọc lật sang chỗ khác thì mới được lưu.
 *
 * Không an toàn đa luồng: gọi trên main thread.
 *
 * @param P Kiểu vị trí trang của màn đọc, so sánh bằng `equals`.
 * @param elapsedRealtimeMs Đồng hồ không bị ảnh hưởng khi người dùng đổi giờ máy.
 */
class ListeningPageHold<P : Any>(private val elapsedRealtimeMs: () -> Long) {
    private var isSpeaking = false

    /** Giọng đọc đã phát và từ đó người đọc chưa tự lật sang chỗ khác. */
    private var isAtVoicePosition = false
    private var holdUntilMs: Long? = null
    private var heldPosition: P? = null

    /**
     * Cập nhật việc giọng đọc có đang phát sách của màn này không.
     *
     * @param speaking `true` khi đang phát hoặc chuẩn bị câu.
     */
    fun onSpeakingChanged(speaking: Boolean) {
        // Trang của câu cuối có thể báo về sau khi giọng đã dừng.
        if (isSpeaking && !speaking) holdFor(SETTLE_MS)
        isSpeaking = speaking
        if (speaking) isAtVoicePosition = true
    }

    /**
     * Giữ thêm một lúc, dùng khi trang vừa được mở ở chỗ nghe dở và chưa báo vị trí.
     *
     * @param durationMs Thời gian giữ, tính bằng mili giây.
     */
    fun holdFor(durationMs: Long) {
        holdUntilMs = elapsedRealtimeMs() + durationMs
    }

    /**
     * Gọi khi màn đọc hiện lại sau khi bị che hoặc tắt màn hình. Trang không được vẽ trong lúc ẩn, nên vị trí do giọng
     * đọc đưa tới có thể báo về rất lâu sau khi giọng đã dừng; phải chờ thêm mới biết người đọc có tự lật không.
     */
    fun onScreenShown() {
        if (isAtVoicePosition) holdFor(OPENING_MS)
    }

    /**
     * Cho biết một vị trí trang có phải do giọng đọc đưa tới không.
     *
     * @param position Vị trí trang đang hiện.
     * @return `true` thì không được lưu làm chỗ đọc.
     */
    fun isHeld(position: P): Boolean {
        val isSettling = holdUntilMs?.let { elapsedRealtimeMs() < it } == true
        if (isSpeaking || isSettling) {
            heldPosition = position
            return true
        }
        if (position == heldPosition) return true
        heldPosition = null
        isAtVoicePosition = false
        return false
    }

    companion object {
        /** Thời gian chờ trang ở chỗ nghe dở dựng xong và báo vị trí. */
        const val OPENING_MS = 5_000L

        private const val SETTLE_MS = 1_500L
    }
}
