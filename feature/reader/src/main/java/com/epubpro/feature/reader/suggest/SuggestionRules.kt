package com.epubpro.feature.reader.suggest

import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule

/**
 * Số quy tắc cũ sẽ chạy lại nếu bật phần đang tắt: lọc chữ hoặc từ điển phát âm.
 *
 * @param isSpeech `true` để xét từ điển phát âm, `false` để xét lọc chữ trên trang.
 * @return `0` khi phần đó đang bật hoặc không còn quy tắc nào của phần đó đang bật.
 */
internal fun ContentFilterPreferences.rulesRevivedByEnabling(isSpeech: Boolean): Int {
    val isOn = if (isSpeech) isPronunciationEnabled else isFilterEnabled
    return if (isOn) 0 else rules.count { it.isSpeechOnly == isSpeech && it.isEnabled && it.pattern.isNotBlank() }
}

/**
 * Thêm quy tắc xóa cả đoạn cho các gợi ý đã chọn và bật lọc chữ; quy tắc trùng được dùng lại.
 *
 * @param suggestions Gợi ý đã chọn.
 * @param keepOldRules `false` thì tắt riêng từng quy tắc cũ cùng loại (không xóa), chỉ quy tắc mới chạy.
 * @return Cấu hình mới.
 */
internal fun ContentFilterPreferences.withJunkRules(
    suggestions: List<JunkSuggestion>,
    keepOldRules: Boolean
): ContentFilterPreferences = withSuggestedRules(
    suggestions = suggestions,
    isSpeech = false,
    keepOldRules = keepOldRules,
    isSame = { rule, suggestion ->
        rule.isWholeParagraph && !rule.isSpeechOnly && rule.isRegex == suggestion.isRegex &&
            rule.pattern.equals(suggestion.pattern, ignoreCase = !rule.isCaseSensitive && !rule.isRegex)
    },
    update = { rule, _ -> rule.copy(replacement = "", isEnabled = true) },
    create = { ContentFilterRule(pattern = it.pattern, isRegex = it.isRegex, isWholeParagraph = true) }
)

/**
 * Thêm quy tắc phát âm cho các từ đã chọn và bật từ điển phát âm; quy tắc trùng mẫu được đổi cách đọc và bật lại.
 *
 * @param readings Từng gợi ý kèm chuỗi thay thế đã duyệt (xem [ReadingSuggestion.replacementFor]).
 * @param keepOldRules `false` thì tắt riêng từng quy tắc cũ cùng loại (không xóa), chỉ quy tắc mới chạy.
 * @return Cấu hình mới.
 */
internal fun ContentFilterPreferences.withReadingRules(
    readings: List<Pair<ReadingSuggestion, String>>,
    keepOldRules: Boolean
): ContentFilterPreferences = withSuggestedRules(
    suggestions = readings,
    isSpeech = true,
    keepOldRules = keepOldRules,
    isSame = { rule, (suggestion, _) ->
        rule.isSpeechOnly && rule.bookId == null && !rule.isWholeParagraph && rule.isRegex == suggestion.isRegex &&
            rule.pattern == suggestion.pattern
    },
    // Quy tắc cũ không phân biệt hoa thường mà giữ nguyên thì "KO" sẽ đổi luôn mọi chữ "ko".
    update = { rule, (_, replacement) ->
        val isCaseSensitive = rule.isCaseSensitive || rule.pattern.any(Char::isUpperCase)
        rule.copy(replacement = replacement, isEnabled = true, isCaseSensitive = isCaseSensitive)
    },
    create = { (suggestion, replacement) -> readingRule(suggestion, replacement) }
)

/**
 * Quy tắc chỉ đổi cách đọc, phân biệt hoa thường.
 *
 * @param suggestion Gợi ý cách đọc.
 * @param replacement Chuỗi thay thế.
 * @return Quy tắc mới.
 */
internal fun readingRule(suggestion: ReadingSuggestion, replacement: String): ContentFilterRule =
    ContentFilterRule(
        pattern = suggestion.pattern,
        replacement = replacement,
        isRegex = suggestion.isRegex,
        isSpeechOnly = true,
        isCaseSensitive = true
    )

/**
 * Phần chung khi áp dụng gợi ý: cập nhật quy tắc trùng hoặc thêm mới, rồi bật phần tương ứng.
 *
 * @param suggestions Gợi ý đã chọn.
 * @param isSpeech `true` khi là quy tắc phát âm: chỉ bật từ điển phát âm và chỉ đụng tới quy tắc phát âm.
 * @param keepOldRules `false` thì tắt các quy tắc cũ cùng loại.
 * @param isSame Quy tắc đã có ứng với gợi ý.
 * @param update Sửa quy tắc trùng.
 * @param create Tạo quy tắc mới.
 * @return Cấu hình mới.
 */
private fun <T> ContentFilterPreferences.withSuggestedRules(
    suggestions: List<T>,
    isSpeech: Boolean,
    keepOldRules: Boolean,
    isSame: (ContentFilterRule, T) -> Boolean,
    update: (ContentFilterRule, T) -> ContentFilterRule,
    create: (T) -> ContentFilterRule
): ContentFilterPreferences {
    var updated = if (keepOldRules) {
        rules
    } else {
        rules.map { if (it.isSpeechOnly == isSpeech) it.copy(isEnabled = false) else it }
    }
    suggestions.forEach { suggestion ->
        val existing = updated.firstOrNull { isSame(it, suggestion) }
        updated = if (existing != null) {
            updated.map { if (it.id == existing.id) update(it, suggestion) else it }
        } else {
            updated + create(suggestion)
        }
    }
    return withEnabledPart(isSpeech).copy(rules = updated)
}

/**
 * Bật phần lọc mà một quy tắc thuộc về, phần kia giữ nguyên.
 *
 * @param isSpeech `true` để bật từ điển phát âm, `false` để bật lọc chữ trên trang.
 * @return Cấu hình mới.
 */
internal fun ContentFilterPreferences.withEnabledPart(isSpeech: Boolean): ContentFilterPreferences =
    if (isSpeech) copy(isPronunciationEnabled = true) else copy(isFilterEnabled = true)
