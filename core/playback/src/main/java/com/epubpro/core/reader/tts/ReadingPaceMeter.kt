package com.epubpro.core.reader.tts

/**
 * Đo giọng đọc nhanh chậm ra sao khi đang nghe sách. Tính từ lúc xong câu này tới lúc xong câu sau, nên gồm cả khoảng
 * nghỉ giữa hai câu.
 *
 * @param now Đồng hồ tính bằng mili giây, không lùi khi người dùng chỉnh giờ.
 */
internal class ReadingPaceMeter(private val now: () -> Long) {
    private var lastDoneAt: Long? = null
    private var lastVoice: Any? = null
    private var characters = 0
    private var elapsedMs = 0L

    /**
     * Gọi khi đọc xong một câu.
     *
     * @param voice Giọng và tốc độ đang dùng; đổi giọng thì đo lại từ đầu.
     * @param length Số ký tự của câu.
     * @param speed Tốc độ đang chọn.
     * @return Số ký tự mỗi giây ở tốc độ 1.0 khi đã nghe đủ dài, `null` khi chưa đủ.
     */
    fun onSentenceDone(voice: Any, length: Int, speed: Float): Float? {
        if (voice != lastVoice) reset()
        lastVoice = voice
        val doneAt = now()
        val previousDoneAt = lastDoneAt
        lastDoneAt = doneAt
        if (previousDoneAt == null || doneAt <= previousDoneAt) return null
        characters += length
        elapsedMs += doneAt - previousDoneAt
        if (characters < MIN_CHARACTERS) return null
        val pace = characters * 1_000f / elapsedMs / speed
        characters = 0
        elapsedMs = 0L
        return pace.takeIf { it in PLAUSIBLE }
    }

    /** Bỏ phần đang đo dở, gọi khi dừng, tua hoặc câu phải đọc lại. */
    fun reset() {
        lastDoneAt = null
        characters = 0
        elapsedMs = 0L
    }

    private companion object {
        /** Khoảng một phút nghe. */
        const val MIN_CHARACTERS = 1_000
        val PLAUSIBLE = 6f..40f
    }
}
