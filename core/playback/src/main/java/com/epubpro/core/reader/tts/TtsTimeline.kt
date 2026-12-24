package com.epubpro.core.reader.tts

/**
 * Chỗ đang nghe trên dòng thời gian của chương. Thời lượng là ước lượng theo độ dài chữ và tốc độ đọc.
 *
 * @property positionMs Đã nghe được bao lâu.
 * @property durationMs Độ dài cả chương; 0 khi chưa nạp nội dung.
 */
data class TtsTimeline(val positionMs: Long = 0L, val durationMs: Long = 0L)
