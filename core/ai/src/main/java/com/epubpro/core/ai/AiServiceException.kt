package com.epubpro.core.ai

/** Lý do một lượt gọi AI thất bại. Màn hình dựa vào đây để chọn câu báo cho người đọc. */
enum class AiErrorReason {
    /** Chưa có Gemini API key. */
    MISSING_API_KEY,

    /** Chương không có đoạn văn nào để gửi đi. */
    NO_TEXT,

    /** Không kết nối được tới Gemini. */
    NETWORK,

    /** Gemini trả lời nhưng dữ liệu không đúng định dạng đã yêu cầu. */
    INVALID_RESPONSE,

    /** Gemini từ chối trả lời vì bộ lọc nội dung của họ. */
    CONTENT_BLOCKED,

    /** Bản AI trả về lệch cấu trúc, thiếu đoạn hoặc dài ngắn bất thường so với chương gốc. */
    CONTENT_MISMATCH,

    /** Bản AI bỏ qua một quy tắc thuật ngữ; thuật ngữ nằm ở [AiServiceException.detail]. */
    RULE_VIOLATED,

    /** Gemini từ chối vì yêu cầu không hợp lệ (HTTP 400). */
    INVALID_REQUEST,

    /** API key sai hoặc không có quyền dùng model (HTTP 401, 403). */
    INVALID_API_KEY,

    /** Model đã chọn không dùng được (HTTP 404). */
    MODEL_UNAVAILABLE,

    /** Gemini đang quá tải hoặc tạm ngừng (HTTP 408, 5xx). */
    SERVICE_UNAVAILABLE,

    /** Hết hạn mức hoặc gửi quá nhanh (HTTP 429). */
    QUOTA_EXCEEDED,

    /** Mã HTTP khác; mã nằm ở [AiServiceException.detail]. */
    UNKNOWN
}

/**
 * Lỗi của tính năng AI thuần Việt.
 *
 * [message] chỉ dành cho log. Câu hiện lên màn hình lấy theo [reason], hoặc [serverMessage] nếu có.
 *
 * @property reason Lý do lỗi.
 * @property serverMessage Câu giải thích do Gemini gửi kèm, chỉ có khi nó nói rõ hơn câu chung của app.
 * @property detail Dữ liệu chèn vào câu hiển thị: thuật ngữ bị vi phạm hoặc mã HTTP; rỗng nếu không có.
 * @property retryable `true` nếu gửi lại yêu cầu y như cũ có thể thành công.
 */
class AiServiceException(
    val reason: AiErrorReason,
    val serverMessage: String? = null,
    val detail: String = "",
    val retryable: Boolean = false,
    cause: Throwable? = null
) : Exception("$reason $detail".trim(), cause)

/**
 * Bản AI trả về làm mất một thuật ngữ mà quy tắc của người đọc yêu cầu giữ hoặc thay.
 *
 * @property term Thuật ngữ gốc trong quy tắc bị vi phạm.
 */
internal class AiRuleViolationException(
    val term: String
) : IllegalArgumentException("AI vi phạm quy tắc “$term”")
