package com.epubpro.domain.model

/**
 * Một câu máy đọc không đọc được nên đã bỏ qua, để người dùng nghe bù. Câu người dùng tự tua qua không nằm ở đây.
 *
 * @property recordedAt Lúc bỏ qua, tính bằng mili giây epoch.
 * @property chapterIndex Chương chứa câu, bắt đầu từ 0.
 * @property chapterTitle Tên chương.
 * @property paragraphIndex Đoạn chứa câu.
 * @property fraction Câu bắt đầu ở phần nào của đoạn, từ 0 tới 1.
 * @property text Chữ của câu như trên trang, đủ để đọc lại mà không cần mở chương.
 */
data class MissedSentence(
    val recordedAt: Long,
    val chapterIndex: Int,
    val chapterTitle: String,
    val paragraphIndex: Int,
    val fraction: Float,
    val text: String
) {
    /**
     * Cho biết câu này có nằm ở một chỗ cho trước không.
     *
     * @param chapterIndex Chương.
     * @param paragraphIndex Đoạn.
     * @param fraction Phần của đoạn.
     * @return `true` khi trùng chỗ.
     */
    fun isAt(chapterIndex: Int, paragraphIndex: Int, fraction: Float): Boolean =
        this.chapterIndex == chapterIndex && this.paragraphIndex == paragraphIndex && this.fraction == fraction
}
