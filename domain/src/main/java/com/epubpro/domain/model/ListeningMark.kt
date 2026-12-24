package com.epubpro.domain.model

/**
 * Một chỗ đã nghe tới, kèm giờ nghe, để tìm lại khi ngủ quên hoặc lỡ nhảy đi chỗ khác.
 *
 * @property recordedAt Lúc nghe tới, tính bằng mili giây epoch.
 * @property chapterIndex Chương đang nghe, bắt đầu từ 0.
 * @property paragraphIndex Đoạn đang nghe trong chương.
 * @property fraction Câu bắt đầu ở phần nào của đoạn, từ 0 tới 1.
 * @property text Phần đầu của câu đang nghe.
 */
data class ListeningMark(
    val recordedAt: Long,
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val fraction: Float,
    val text: String
)
