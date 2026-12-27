package com.epubpro.domain.model

/** Loại lỗi tìm thấy trong file truyện. */
enum class StoryIssueType {
    /** Chương không có chữ. */
    EMPTY,

    /** Nội dung trùng với một chương khác. */
    DUPLICATE_TEXT,

    /** Hai chương cùng số nhưng nội dung khác nhau. */
    DUPLICATE_NUMBER,

    /** Thiếu một hay nhiều số chương. */
    GAP,

    /** Số chương nhỏ hơn chương đứng trước. */
    OUT_OF_ORDER,

    /** Còn nhiều chữ Hán chưa dịch. */
    HAN_TEXT,

    /** Dòng quảng cáo của trang đăng. */
    AD,

    /** Ngắn bất thường so với các chương lân cận. */
    SHORT
}

/** Mức chắc chắn của một phát hiện. */
enum class IssueConfidence { HIGH, MEDIUM, LOW }

/** Người đọc đã làm gì với một phát hiện. */
enum class StoryIssueStatus { NEW, IGNORED, REPORTED }

/**
 * Một chỗ có vẻ lỗi trong file truyện.
 *
 * @property key Khóa ổn định theo loại, chương và nội dung; nội dung đổi thì khóa đổi nên lần bỏ qua cũ hết hiệu lực.
 * @property type Loại lỗi.
 * @property chapterIndex Chương để mở xem.
 * @property chapterTitle Tên chương đó.
 * @property excerpt Chữ trích từ chương, rỗng khi chương không có chữ.
 * @property first Số thứ nhất của lý do: số chương thiếu đầu tiên, số chương trùng, độ dài… tùy loại.
 * @property second Số thứ hai của lý do.
 * @property relatedChapterIndex Chương liên quan, chẳng hạn chương bị trùng; `null` khi không có.
 * @property confidence Mức chắc chắn.
 * @property status Người đọc đã bỏ qua hoặc báo lỗi chưa.
 */
data class StoryIssue(
    val key: String,
    val type: StoryIssueType,
    val chapterIndex: Int,
    val chapterTitle: String,
    val excerpt: String,
    val first: Int = 0,
    val second: Int = 0,
    val relatedChapterIndex: Int? = null,
    val confidence: IssueConfidence,
    val status: StoryIssueStatus = StoryIssueStatus.NEW
)

/**
 * Kết quả soát lỗi gần nhất của một sách.
 *
 * @property bookId ID sách.
 * @property signature Dấu hiệu của bản sách đã soát; khác bản hiện tại thì cần soát lại.
 * @property chapterCount Số chương đã soát.
 * @property issues Các chỗ có vẻ lỗi, theo thứ tự truyện.
 * @property checkedAt Thời điểm soát (epoch ms).
 */
data class StoryCheck(
    val bookId: String,
    val signature: String,
    val chapterCount: Int,
    val issues: List<StoryIssue>,
    val checkedAt: Long
)
