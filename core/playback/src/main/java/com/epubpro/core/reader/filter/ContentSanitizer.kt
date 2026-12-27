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

        val activeRules = preferences.rules.filter(::isPartialRule)
        if (activeRules.isEmpty()) return null

        val patternParts = activeRules.mapNotNull { rule ->
            // Cả biểu thức gộp bỏ qua hoa thường, nên quy tắc phân biệt hoa thường phải tự tắt cờ đó.
            val group = if (rule.isCaseSensitive) "(?-i:" else "(?:"
            if (rule.isRegex) {
                runCatching {
                    Regex(rule.pattern)
                    "$group${rule.pattern})"
                }.getOrNull()
            } else {
                "$group${literalWordPattern(rule.pattern)})"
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
     * Quy tắc cả đoạn bị bỏ qua vì [text] có thể chỉ là một câu; xem [WholeParagraphFilter].
     *
     * @param text Văn bản gốc cần xử lý.
     * @param preferences Cấu hình lọc và thay thế nội dung.
     * @return Văn bản sau khi đã áp dụng các quy tắc thay thế.
     */
    fun sanitize(text: String, preferences: ContentFilterPreferences): String {
        if (text.isEmpty() || !preferences.isFilterEnabled || preferences.rules.isEmpty()) return text

        if (preferences.rules.none(::isPartialRule)) return text

        var result = text
        for ((regex, replacement) in compiledRules(preferences.rules)) {
            result = result.replace(regex) { replacement }
        }

        // Chuẩn hóa khoảng trắng thừa (ví dụ: "anh  em" -> "anh em")
        return result.replace(WHITESPACE, " ").trim()
    }

    /**
     * Lấy các quy tắc đang bật đã biên dịch, chỉ biên dịch khi danh sách chưa có trong bộ nhớ.
     *
     * Khóa so sánh theo giá trị vì người gọi tạo danh sách mới mỗi lần (`forDisplay()`/`forSpeech()`).
     * Biên dịch ngoài khóa để một luồng đang biên dịch không chặn luồng khác.
     *
     * @param rules Toàn bộ quy tắc của cấu hình, kể cả quy tắc đang tắt.
     * @return Cặp biểu thức và chữ thay thế theo thứ tự quy tắc; quy tắc có Regex hỏng bị bỏ qua.
     */
    private fun compiledRules(rules: List<ContentFilterRule>): List<Pair<Regex, String>> {
        synchronized(compiledCache) { compiledCache[rules] }?.let { return it }

        val compiled = rules.filter(::isPartialRule).mapNotNull { rule ->
            runCatching {
                val pattern = if (rule.isRegex) rule.pattern else literalWordPattern(rule.pattern)
                val options = if (rule.isCaseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
                Regex(pattern, options) to rule.replacement
            }.getOrNull()
        }
        // Chép danh sách khóa để người gọi có sửa danh sách gốc cũng không làm hỏng bộ nhớ.
        synchronized(compiledCache) { compiledCache[rules.toList()] = compiled }
        return compiled
    }

    /**
     * Cho biết quy tắc có được áp lên một phần của chữ (không phải cả đoạn) hay không.
     *
     * @param rule Quy tắc cần xét.
     * @return `true` khi quy tắc đang bật, có mẫu và không phải quy tắc cả đoạn.
     */
    private fun isPartialRule(rule: ContentFilterRule): Boolean =
        rule.isEnabled && rule.pattern.isNotBlank() && !rule.isWholeParagraph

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

    /** Đủ cho hai cấu hình hiển thị/phát âm xen kẽ, cả khi người đọc vừa sửa quy tắc. */
    private const val CACHE_SIZE = 4

    /** Bộ nhớ LRU (xếp theo lần truy cập); mọi thao tác phải nằm trong `synchronized`. */
    private val compiledCache =
        object : LinkedHashMap<List<ContentFilterRule>, List<Pair<Regex, String>>>(CACHE_SIZE, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<List<ContentFilterRule>, List<Pair<Regex, String>>>
            ): Boolean = size > CACHE_SIZE
        }

    internal val WHITESPACE = Regex("""[\s\p{Z}\u200B\uFEFF]+""")
    private const val WORD_CHAR_CLASS = "[\\p{L}\\p{M}\\p{N}_]"
    private val STARTS_WITH_WORD_CHAR = Regex("^$WORD_CHAR_CLASS")
    private val ENDS_WITH_WORD_CHAR = Regex("${WORD_CHAR_CLASS}\\z")
    private const val WORD_START_GUARD = "(?<!$WORD_CHAR_CLASS)"
    private const val WORD_END_GUARD = "(?!$WORD_CHAR_CLASS)"
}
