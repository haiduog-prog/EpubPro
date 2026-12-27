package com.epubpro.domain.model

/**
 * Một đoạn trong truyện làm nguồn cho câu trả lời.
 *
 * @property id Mã trong phạm vi một câu hỏi (`S1`, `S2`…).
 * @property chapterIndex Vị trí chương trong sách.
 * @property chapterTitle Tên chương để hiển thị.
 * @property paragraphIndex Đoạn đầu tiên của trích đoạn.
 * @property fraction Phần đoạn đứng trước trích đoạn (`0..1`).
 * @property text Chữ nguyên văn như trên trang đọc.
 */
data class StoryPassage(
    val id: String,
    val chapterIndex: Int,
    val chapterTitle: String,
    val paragraphIndex: Int,
    val fraction: Float,
    val text: String
)

/**
 * Một ý trong câu trả lời của AI, luôn kèm nguồn.
 *
 * @property text Nội dung.
 * @property sourceIds Mã các [StoryPassage] làm bằng chứng, không bao giờ rỗng.
 */
data class StoryAnswerPart(val text: String, val sourceIds: List<String>)

/**
 * Câu hỏi về truyện đã được trả lời, lưu trên máy.
 *
 * @property id Mã dòng, `0` khi chưa lưu.
 * @property bookId ID sách.
 * @property question Câu hỏi của người đọc.
 * @property passages Các đoạn khớp, theo thứ tự hiển thị.
 * @property answer Câu trả lời của AI; rỗng khi chỉ tìm trên máy hoặc AI không đủ căn cứ.
 * @property isAskedAi `true` khi đã gửi cho AI.
 * @property isCoverageComplete `true` khi mọi chương trước đoạn sớm nhất đều đã đọc và đã được tìm.
 * @property isAboutFirstTime `true` khi câu hỏi hỏi về lần đầu tiên.
 * @property askedAt Thời điểm hỏi (epoch ms).
 */
data class StoryQuestion(
    val id: Long = 0,
    val bookId: String,
    val question: String,
    val passages: List<StoryPassage>,
    val answer: List<StoryAnswerPart> = emptyList(),
    val isAskedAi: Boolean = false,
    val isCoverageComplete: Boolean = false,
    val isAboutFirstTime: Boolean = false,
    val askedAt: Long
)
