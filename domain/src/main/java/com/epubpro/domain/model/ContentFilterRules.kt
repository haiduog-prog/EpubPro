package com.epubpro.domain.model

import java.util.UUID

/**
 * Cho biết hai quy tắc khớp đúng cùng những chữ, chỉ có thể khác chữ thay thế.
 *
 * @param other Quy tắc cần so.
 * @return `true` khi cùng mẫu, cùng phạm vi sách và cùng các cờ.
 */
fun ContentFilterRule.matchesSameAs(other: ContentFilterRule): Boolean =
    isRegex == other.isRegex && bookId == other.bookId && isSpeechOnly == other.isSpeechOnly &&
        isCaseSensitive == other.isCaseSensitive && isWholeParagraph == other.isWholeParagraph &&
        // Regex thì hoa thường đổi nghĩa mẫu: \s và \S trái ngược nhau.
        pattern.equals(other.pattern, ignoreCase = !isCaseSensitive && !isRegex)

/**
 * Tìm quy tắc sẽ bị thay khi người đọc lưu cách thay cho một từ trong lúc đọc.
 *
 * Quy tắc cả đoạn là việc khác với thay chữ trong câu; quy tắc phân biệt hoa thường chỉ trùng khi đúng y chữ.
 *
 * @param pattern Từ gốc hoặc mẫu Regex.
 * @param isRegex `true` nếu [pattern] là Regex.
 * @param isSpeechOnly `true` nếu chỉ đổi cách phát âm.
 * @param bookId Sách duy nhất dùng quy tắc; `null` là mọi sách. Bị bỏ qua khi không phải quy tắc phát âm.
 * @return Quy tắc đang có, `null` khi từ này chưa có quy tắc.
 */
fun ContentFilterPreferences.findReplaceRule(
    pattern: String,
    isRegex: Boolean,
    isSpeechOnly: Boolean,
    bookId: String?
): ContentFilterRule? {
    val normalizedPattern = pattern.trim()
    val scope = bookId.takeIf { isSpeechOnly }
    return rules.firstOrNull { rule ->
        !rule.isWholeParagraph && rule.bookId == scope && rule.isRegex == isRegex && rule.isSpeechOnly == isSpeechOnly &&
            rule.pattern.equals(normalizedPattern, ignoreCase = !isRegex && !rule.isCaseSensitive)
    }
}

/**
 * Thêm/cập nhật quy tắc thay thế từ ngữ và bật phần tương ứng: từ điển phát âm hoặc lọc chữ trên trang.
 *
 * @param pattern Chuỗi từ gốc hoặc mẫu Regex cần tìm kiếm.
 * @param replacement Chuỗi mới thay thế (để trống nếu muốn xóa).
 * @param isRegex `true` nếu mẫu tìm kiếm là biểu thức chính quy.
 * @param isSpeechOnly `true` nếu chỉ đổi cách giọng đọc phát âm.
 * @param bookId Sách duy nhất dùng cách đọc này; `null` là mọi sách. Bị bỏ qua khi không phải quy tắc phát âm.
 * @return Cấu hình bộ lọc mới sau khi đã cập nhật.
 */
fun ContentFilterPreferences.withEnabledReplaceRule(
    pattern: String,
    replacement: String = "",
    isRegex: Boolean = false,
    isSpeechOnly: Boolean = false,
    bookId: String? = null
): ContentFilterPreferences {
    val normalizedPattern = pattern.trim()
    if (normalizedPattern.isEmpty()) return this
    if (isRegex && !isJavaScriptCompatibleRegex(normalizedPattern)) return this

    val matchingRule = findReplaceRule(normalizedPattern, isRegex, isSpeechOnly, bookId)
    val newRules = if (matchingRule != null) {
        rules.map { if (it.id == matchingRule.id) it.copy(replacement = replacement, isEnabled = true) else it }
    } else {
        rules + ContentFilterRule(
            pattern = normalizedPattern,
            replacement = replacement,
            isRegex = isRegex,
            isSpeechOnly = isSpeechOnly,
            bookId = bookId.takeIf { isSpeechOnly }
        )
    }
    return withEnabledPart(isSpeechOnly).copy(rules = newRules)
}

/**
 * Bật phần mà quy tắc vừa lưu thuộc về, để quy tắc có tác dụng ngay.
 *
 * @param isSpeechOnly `true` để bật từ điển phát âm, `false` để bật lọc chữ trên trang.
 * @return Cấu hình đã bật phần đó.
 */
private fun ContentFilterPreferences.withEnabledPart(isSpeechOnly: Boolean): ContentFilterPreferences =
    if (isSpeechOnly) copy(isPronunciationEnabled = true) else copy(isFilterEnabled = true)

/**
 * Chép cách phát âm riêng của một sách sang sách khác, dùng khi truyện đang nghe online được tải về máy. Từ mà sách
 * đích đã có cách đọc thì giữ nguyên.
 *
 * @param fromId ID sách nguồn.
 * @param toId ID sách đích.
 * @return Cấu hình đã thêm quy tắc; chính cấu hình này khi không có gì để chép.
 */
fun ContentFilterPreferences.withBookRulesCopied(fromId: String, toId: String): ContentFilterPreferences {
    val copied = rules.filter { it.bookId == fromId }
        .map { it.copy(id = UUID.randomUUID().toString(), bookId = toId) }
        .filterNot { rule -> rules.any { it.matchesSameAs(rule) } }
    return if (copied.isEmpty()) this else copy(rules = rules + copied)
}

/**
 * Kết quả gộp các quy tắc đọc từ file.
 *
 * @property preferences Cấu hình sau khi gộp.
 * @property added Số quy tắc mới.
 * @property updated Số từ đã có nay đổi theo file.
 */
data class ImportedRules(val preferences: ContentFilterPreferences, val added: Int, val updated: Int)

/**
 * Gộp các cách phát âm đọc từ file. Từ trùng thì lấy cách đọc trong file; có quy tắc được gộp thì bật từ điển.
 *
 * @param incoming Quy tắc trong file.
 * @return Cấu hình mới và số quy tắc thay đổi.
 */
fun ContentFilterPreferences.withImported(incoming: List<ContentFilterRule>): ImportedRules {
    val merged = rules.toMutableList()
    val places = HashMap<String, MutableList<Int>>()
    merged.forEachIndexed { index, rule -> places.getOrPut(rule.pattern.lowercase()) { ArrayList(1) } += index }
    var updated = 0
    val firstNew = merged.size
    val changed = HashSet<Int>()
    incoming.forEach { rule ->
        val slot = places.getOrPut(rule.pattern.lowercase()) { ArrayList(1) }
        val index = slot.firstOrNull { merged[it].matchesSameAs(rule) }
        when {
            index == null -> {
                slot += merged.size
                merged += rule
            }
            merged[index].replacement != rule.replacement || merged[index].isEnabled != rule.isEnabled -> {
                merged[index] = merged[index].copy(replacement = rule.replacement, isEnabled = rule.isEnabled)
                if (index < firstNew && changed.add(index)) updated++
            }
        }
    }
    return ImportedRules(
        preferences = if (incoming.isEmpty()) this else copy(rules = merged, isPronunciationEnabled = true),
        added = merged.size - firstNew,
        updated = updated
    )
}
