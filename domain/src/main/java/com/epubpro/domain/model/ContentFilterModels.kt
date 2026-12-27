package com.epubpro.domain.model

import java.util.UUID

private val JAVA_ONLY_REGEX_MARKERS = listOf("\\Q", "\\E", "\\R", "\\X", "\\N{", "(?>")
private val JAVA_INLINE_FLAGS_REGEX = Regex("""\(\?[imsudx-]+:?""")
private val POSSESSIVE_QUANTIFIER_REGEX = Regex("""(?:[*+?]|\{\d+(?:,\d*)?\})\+""")

/**
 * Kiểm tra Regex có thể chạy nhất quán trên Kotlin và JavaScript WebView.
 *
 * @param pattern Mẫu Regex cần kiểm tra.
 * @return `true` nếu mẫu hợp lệ và không dùng cú pháp Java Regex không có trong JavaScript.
 */
fun isJavaScriptCompatibleRegex(pattern: String): Boolean {
    if (runCatching { Regex(pattern) }.isFailure) return false
    if (JAVA_ONLY_REGEX_MARKERS.any(pattern::contains)) return false
    if (JAVA_INLINE_FLAGS_REGEX.containsMatchIn(pattern)) return false
    if (POSSESSIVE_QUANTIFIER_REGEX.containsMatchIn(pattern)) return false
    if (pattern.contains("\\p{") || pattern.contains("\\P{")) return false
    return true
}

/**
 * Quy tắc lọc & thay thế từ khóa / mẫu văn bản.
 *
 * @param id Định danh duy nhất của quy tắc.
 * @param pattern Mẫu văn bản hoặc biểu thức Regex cần tìm kiếm.
 * @param replacement Chuỗi văn bản mới thay thế. Nếu để trống ("") tương đương với xóa bỏ.
 * @param isRegex `true` nếu mẫu tìm kiếm là biểu thức chính quy (Regex).
 * @param isEnabled `true` nếu quy tắc đang được kích hoạt sử dụng.
 * @param isSpeechOnly `true` nếu chỉ đổi cách giọng đọc phát âm, chữ trên trang giữ nguyên.
 * @param isCaseSensitive `true` nếu chỉ khớp đúng chữ hoa, chữ thường như mẫu.
 * @param isWholeParagraph `true` nếu chỉ khớp khi toàn bộ đoạn trùng mẫu (đã chuẩn hóa khoảng trắng và NFC).
 * @param bookId Sách duy nhất dùng quy tắc này; `null` là mọi sách. Chỉ có nghĩa với quy tắc phát âm.
 */
data class ContentFilterRule(
    val id: String = UUID.randomUUID().toString(),
    val pattern: String,
    val replacement: String = "",
    val isRegex: Boolean = false,
    val isEnabled: Boolean = true,
    val isSpeechOnly: Boolean = false,
    val isCaseSensitive: Boolean = false,
    val isWholeParagraph: Boolean = false,
    val bookId: String? = null
)

/**
 * Cấu hình lọc nội dung của ứng dụng.
 *
 * Hai công tắc độc lập: lọc chữ trên trang và từ điển phát âm. Tắt cái này không làm mất tác dụng của cái kia.
 *
 * @property isFilterEnabled Bật các quy tắc đổi chữ hiển thị.
 * @property rules Mọi quy tắc của cả hai phần.
 * @property isPronunciationEnabled Bật các quy tắc phát âm. Bản cũ chỉ có một công tắc nên mặc định đi theo nó.
 */
data class ContentFilterPreferences(
    val isFilterEnabled: Boolean = false,
    val rules: List<ContentFilterRule> = emptyList(),
    val isPronunciationEnabled: Boolean = isFilterEnabled
) {
    /**
     * Lấy phần áp dụng cho chữ trên trang. Đổi quy tắc hay công tắc phát âm không làm kết quả này thay đổi, nên trang
     * đang đọc không phải nạp lại.
     *
     * @return Cấu hình chỉ còn các quy tắc đổi chữ hiển thị.
     */
    fun forDisplay(): ContentFilterPreferences =
        copy(rules = rules.filterNot { it.isSpeechOnly }, isPronunciationEnabled = false)

    /**
     * Lấy phần chỉ áp dụng cho giọng đọc, dùng tiếp trên chữ đã qua [forDisplay].
     *
     * @param bookId Sách đang đọc; `null` thì chỉ lấy quy tắc dùng cho mọi sách.
     * @return Cấu hình chỉ còn các quy tắc phát âm dùng được cho sách, quy tắc riêng của sách đứng trước;
     *   `isFilterEnabled` của kết quả là công tắc phát âm.
     */
    fun forSpeech(bookId: String? = null): ContentFilterPreferences {
        val (own, shared) = rules
            .filter { it.isSpeechOnly && (it.bookId == null || it.bookId == bookId) }
            .partition { it.bookId != null }
        return ContentFilterPreferences(isPronunciationEnabled, own + shared)
    }

    /**
     * Bỏ mọi quy tắc phát âm riêng của một sách, dùng khi xóa sách.
     *
     * @param bookId Sách bị xóa.
     * @return Cấu hình không còn quy tắc của sách đó.
     */
    fun withoutBook(bookId: String): ContentFilterPreferences = copy(rules = rules.filterNot { it.bookId == bookId })
}
