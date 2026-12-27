package com.epubpro.core.reader.filter

import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule
import java.util.TreeMap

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
     * Khi cấu hình chỉ gồm quy tắc phát âm (`forSpeech()`), các từ nguyên văn được thay cùng một lượt: từ dài thắng từ
     * ngắn nằm trong nó, quy tắc riêng của sách thắng quy tắc chung, và chữ vừa thay không bị quy tắc khác đổi tiếp.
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

        val compiled = compiledRules(preferences.rules)
        var result = if (compiled.onePass.isEmpty()) text else replaceInOnePass(text, compiled.onePass)
        for ((regex, replacement) in compiled.sequential) {
            result = result.replace(regex) { replacement }
        }

        // Chuẩn hóa khoảng trắng thừa (ví dụ: "anh  em" -> "anh em")
        return result.replace(WHITESPACE, " ").trim()
    }

    /**
     * Thay các từ nguyên văn trong một lượt trên chữ gốc; mỗi chỗ thuộc về quy tắc đứng trước.
     *
     * @param text Chữ cần đổi cách đọc.
     * @param rules Biểu thức và chữ thay thế, ưu tiên cao đứng trước.
     * @return Chữ đã thay.
     */
    private fun replaceInOnePass(text: String, rules: List<Pair<Regex, String>>): String {
        val claimed = TreeMap<Int, Pair<Int, String>>()
        for ((regex, replacement) in rules) {
            regex.findAll(text).forEach { match ->
                val start = match.range.first
                val end = match.range.last + 1
                val before = claimed.lowerEntry(end)
                if (end > start && (before == null || before.value.first <= start)) claimed[start] = end to replacement
            }
        }
        if (claimed.isEmpty()) return text
        return buildString {
            var position = 0
            claimed.forEach { (start, value) ->
                append(text, position, start).append(value.second)
                position = value.first
            }
            append(text, position, text.length)
        }
    }

    /**
     * Quy tắc đã biên dịch của một cấu hình.
     *
     * @property onePass Từ nguyên văn của từ điển phát âm, thay cùng một lượt, ưu tiên cao đứng trước.
     * @property sequential Quy tắc còn lại, áp lần lượt theo thứ tự.
     */
    private class CompiledRules(val onePass: List<Pair<Regex, String>>, val sequential: List<Pair<Regex, String>>)

    /**
     * Lấy các quy tắc đang bật đã biên dịch, chỉ biên dịch khi danh sách chưa có trong bộ nhớ.
     *
     * Khóa so sánh theo giá trị vì người gọi tạo danh sách mới mỗi lần (`forDisplay()`/`forSpeech()`).
     * Biên dịch ngoài khóa để một luồng đang biên dịch không chặn luồng khác.
     *
     * @param rules Toàn bộ quy tắc của cấu hình, kể cả quy tắc đang tắt.
     * @return Các quy tắc đã biên dịch; quy tắc có Regex hỏng bị bỏ qua.
     */
    private fun compiledRules(rules: List<ContentFilterRule>): CompiledRules {
        synchronized(compiledCache) { compiledCache[rules] }?.let { return it }

        val active = rules.filter(::isPartialRule)
        val (words, others) = if (active.all { it.isSpeechOnly }) {
            active.partition { !it.isRegex }
        } else {
            emptyList<ContentFilterRule>() to active
        }
        val byPriority = compareByDescending<ContentFilterRule> { it.bookId != null }
            .thenByDescending { it.pattern.length }
        val compiled = CompiledRules(
            onePass = words.sortedWith(byPriority).mapNotNull(::compile),
            sequential = others.mapNotNull(::compile)
        )
        // Chép danh sách khóa để người gọi có sửa danh sách gốc cũng không làm hỏng bộ nhớ.
        synchronized(compiledCache) { compiledCache[rules.toList()] = compiled }
        return compiled
    }

    /**
     * Biên dịch một quy tắc.
     *
     * @param rule Quy tắc đang bật.
     * @return Biểu thức kèm chữ thay thế, hoặc `null` khi Regex hỏng.
     */
    private fun compile(rule: ContentFilterRule): Pair<Regex, String>? = runCatching {
        val pattern = if (rule.isRegex) rule.pattern else literalWordPattern(rule.pattern)
        val options = if (rule.isCaseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
        Regex(pattern, options) to rule.replacement
    }.getOrNull()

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
        object : LinkedHashMap<List<ContentFilterRule>, CompiledRules>(CACHE_SIZE, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<List<ContentFilterRule>, CompiledRules>
            ): Boolean = size > CACHE_SIZE
        }

    internal val WHITESPACE = Regex("""[\s\p{Z}\u200B\uFEFF]+""")
    private const val WORD_CHAR_CLASS = "[\\p{L}\\p{M}\\p{N}_]"
    private val STARTS_WITH_WORD_CHAR = Regex("^$WORD_CHAR_CLASS")
    private val ENDS_WITH_WORD_CHAR = Regex("${WORD_CHAR_CLASS}\\z")
    private const val WORD_START_GUARD = "(?<!$WORD_CHAR_CLASS)"
    private const val WORD_END_GUARD = "(?!$WORD_CHAR_CLASS)"
}
