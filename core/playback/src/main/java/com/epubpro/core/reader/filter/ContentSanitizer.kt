package com.epubpro.core.reader.filter

import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule

/**
 * Đối tượng xử lý làm sạch và thay thế từ ngữ trong văn bản cho TTS Engine.
 */
object ContentSanitizer {

    /**
     * Biên dịch danh sách quy tắc lọc thành một đối tượng [Regex] duy nhất để phát hiện nhanh.
     * Trả về null nếu tính năng bị tắt hoặc không có quy tắc nào hợp lệ.
     *
     * @param preferences Cấu hình lọc và thay thế.
     * @return Biểu thức [Regex] tổng hợp các quy tắc đang bật.
     */
    fun compileCombinedRegex(preferences: ContentFilterPreferences): Regex? {
        if (!preferences.isFilterEnabled || preferences.rules.isEmpty()) return null

        val activeRules = preferences.rules.filter { it.isEnabled && it.pattern.isNotBlank() }
        if (activeRules.isEmpty()) return null

        val patternParts = activeRules.mapNotNull { rule ->
            if (rule.isRegex) {
                runCatching {
                    Regex(rule.pattern)
                    "(?:${rule.pattern})"
                }.getOrNull()
            } else {
                "(?:${literalWordPattern(rule.pattern)})"
            }
        }

        if (patternParts.isEmpty()) return null

        val combinedPattern = patternParts.joinToString("|")
        return runCatching {
            Regex(combinedPattern, RegexOption.IGNORE_CASE)
        }.getOrNull()
    }

    /**
     * Xử lý làm sạch và thay thế từ ngữ trong văn bản theo cấu hình:
     * Thay thế các từ trùng khớp theo [ContentFilterRule.replacement] và chuẩn hóa khoảng trắng thừa.
     *
     * @param text Văn bản gốc cần xử lý.
     * @param preferences Cấu hình lọc và thay thế nội dung.
     * @return Văn bản sau khi đã áp dụng các quy tắc thay thế.
     */
    fun sanitize(text: String, preferences: ContentFilterPreferences): String {
        if (text.isEmpty() || !preferences.isFilterEnabled || preferences.rules.isEmpty()) return text

        val activeRules = preferences.rules.filter { it.isEnabled && it.pattern.isNotBlank() }
        if (activeRules.isEmpty()) return text

        var result = text
        for (rule in activeRules) {
            val regex = if (rule.isRegex) {
                runCatching { Regex(rule.pattern, RegexOption.IGNORE_CASE) }.getOrNull()
            } else {
                runCatching { Regex(literalWordPattern(rule.pattern), RegexOption.IGNORE_CASE) }.getOrNull()
            }
            if (regex != null) {
                result = result.replace(regex) { rule.replacement }
            }
        }

        // Chuẩn hóa khoảng trắng thừa (ví dụ: "anh  em" -> "anh em")
        return result.replace(WHITESPACE, " ").trim()
    }

    /**
     * Tạo mẫu Regex cho quy tắc thường (không phải Regex): khớp nguyên văn và chỉ khớp trọn từ.
     *
     * Phía nào của mẫu bắt đầu/kết thúc bằng chữ hoặc số thì phía đó không được dính liền với chữ,
     * dấu thanh (dạng tổ hợp NFD) hoặc số khác. Nhờ vậy "hạc" không khớp bên trong "thạch".
     * Không dùng `\b` vì `\b` của JavaScript không coi chữ có dấu tiếng Việt là ký tự của từ;
     * phía WebView (`CssInjector`) dùng cùng quy tắc này để Reader và TTS lọc giống nhau.
     *
     * @param pattern Chuỗi nguyên văn người dùng nhập.
     * @return Mẫu Regex đã escape kèm ràng buộc ranh giới từ ở hai đầu khi cần.
     */
    internal fun literalWordPattern(pattern: String): String {
        val prefix = if (STARTS_WITH_WORD_CHAR.containsMatchIn(pattern)) WORD_START_GUARD else ""
        val suffix = if (ENDS_WITH_WORD_CHAR.containsMatchIn(pattern)) WORD_END_GUARD else ""
        // Khoảng trắng lấy từ EPUB có thể là &nbsp;, khoảng hẹp hoặc nhiều ký tự xuống dòng.
        val literal = pattern.split(WHITESPACE).joinToString(WHITESPACE.pattern) { Regex.escape(it) }
        return prefix + literal + suffix
    }

    private val WHITESPACE = Regex("""[\s\p{Z}\u200B\uFEFF]+""")
    private const val WORD_CHAR_CLASS = "[\\p{L}\\p{M}\\p{N}_]"
    private val STARTS_WITH_WORD_CHAR = Regex("^$WORD_CHAR_CLASS")
    private val ENDS_WITH_WORD_CHAR = Regex("${WORD_CHAR_CLASS}\\z")
    private const val WORD_START_GUARD = "(?<!$WORD_CHAR_CLASS)"
    private const val WORD_END_GUARD = "(?!$WORD_CHAR_CLASS)"
}
