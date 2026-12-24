package com.epubpro.core.reader.tts

import com.epubpro.domain.model.TtsChunk

/** Chọn câu bắt đầu khi nghe tiếp sau một lúc nghỉ: nghỉ càng lâu thì lùi càng xa để nhớ lại mạch truyện. */
internal object TtsResumeRewind {
    private const val MINUTE_MS = 60_000L

    /**
     * Tính câu nên đọc lại từ đó. Luôn lùi trọn câu và không lùi sang chương trước.
     *
     * @param chunks Các câu của chương.
     * @param index Câu đang nghe dở.
     * @param awayMs Thời gian từ lúc nghe lần cuối; số âm (đồng hồ máy bị chỉnh lùi) coi như không nghỉ.
     * @return Vị trí câu bắt đầu, không lớn hơn [index].
     */
    fun startIndex(chunks: List<TtsChunk>, index: Int, awayMs: Long): Int {
        // Giọng đọc khoảng 15 ký tự mỗi giây, nên các mức này là chừng 7, 15 và 30 giây.
        var characters = when {
            awayMs < 5 * MINUTE_MS -> 0
            awayMs < 60 * MINUTE_MS -> 100
            awayMs < 24 * 60 * MINUTE_MS -> 220
            else -> 450
        }
        var start = index
        while (characters > 0 && start > 0) {
            start--
            characters -= chunks[start].text.length
        }
        return start
    }
}
