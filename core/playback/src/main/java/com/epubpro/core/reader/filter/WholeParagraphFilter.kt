package com.epubpro.core.reader.filter

import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule
import com.epubpro.domain.model.TtsChunk
import java.text.Normalizer
import kotlin.math.abs

/**
 * Áp các quy tắc "cả đoạn" lên những câu của một chương.
 *
 * Trang lọc theo đoạn còn giọng đọc và phần trích lọc theo câu, nên các câu cùng đoạn phải được ghép lại rồi mới
 * so. Kết quả được nhớ theo đoạn vì giọng đọc hỏi lại cho từng câu trên main thread. Quy tắc luôn so với chữ gốc
 * của đoạn, trước mọi quy tắc thay thế khác (giống `CssInjector`). Không dùng chung giữa nhiều luồng.
 *
 * @param chunks Các câu (hoặc phần đoạn) của chương theo thứ tự, chưa qua bộ lọc.
 * @param preferences Cấu hình lọc cần áp; chỉ các quy tắc cả đoạn đang bật được dùng.
 */
class WholeParagraphFilter(private val chunks: List<TtsChunk>, preferences: ContentFilterPreferences) {

    private val matchers = if (preferences.isFilterEnabled) compile(preferences.rules) else emptyList()

    /** Theo `paragraphIndex`: câu đầu của đoạn và chữ thay cả đoạn, `null` khi không quy tắc nào khớp. */
    private val results = HashMap<Int, Pair<Int, String?>>()

    /**
     * Cho biết câu ở [index] thành chữ gì nếu cả đoạn chứa nó khớp một quy tắc.
     *
     * @param index Vị trí câu trong chương.
     * @return `null` khi đoạn không khớp; ngược lại câu đầu của đoạn nhận chữ thay thế, các câu còn lại rỗng.
     */
    fun textFor(index: Int): String? {
        if (matchers.isEmpty()) return null
        val (first, replacement) = results.getOrPut(chunks[index].paragraphIndex) { evaluate(index) }
        return replacement?.let { if (index == first) it else "" }
    }

    /**
     * Ghép đoạn chứa một câu rồi so với các quy tắc.
     *
     * @param index Vị trí một câu của đoạn.
     * @return Câu đầu của đoạn và chữ thay thế.
     */
    private fun evaluate(index: Int): Pair<Int, String?> {
        val paragraph = chunks[index].paragraphIndex
        var first = index
        while (first > 0 && chunks[first - 1].paragraphIndex == paragraph) first--
        var end = index + 1
        while (end < chunks.size && chunks[end].paragraphIndex == paragraph) end++
        return first to match(joinParagraph(chunks.subList(first, end)), matchers)
    }

    /** Một quy tắc cả đoạn đã biên dịch. */
    class Matcher internal constructor(internal val regex: Regex, internal val replacement: String)

    companion object {
        /**
         * Chuẩn hóa chữ trước khi so cả đoạn: NFC, gộp mọi khoảng trắng (kể cả nbsp) và cắt hai đầu.
         *
         * @param text Chữ cần chuẩn hóa.
         * @return Chữ đã chuẩn hóa.
         */
        fun normalize(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFC)
            .replace(ContentSanitizer.WHITESPACE, " ")
            .trim()

        /**
         * Biên dịch các quy tắc cả đoạn đang bật.
         *
         * @param rules Mọi quy tắc của cấu hình.
         * @return Các quy tắc theo thứ tự; Regex hỏng bị bỏ qua.
         */
        fun compile(rules: List<ContentFilterRule>): List<Matcher> = rules
            .filter { it.isEnabled && it.isWholeParagraph && it.pattern.isNotBlank() }
            .mapNotNull { rule ->
                runCatching {
                    val pattern = if (rule.isRegex) {
                        Normalizer.normalize(rule.pattern, Normalizer.Form.NFC).replace('\u00A0', ' ')
                    } else {
                        Regex.escape(normalize(rule.pattern))
                    }
                    val options = if (rule.isCaseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
                    Matcher(Regex(pattern, options), rule.replacement)
                }.getOrNull()
            }

        /**
         * Tìm quy tắc đầu tiên khớp trọn một đoạn.
         *
         * @param paragraph Chữ của cả đoạn, chưa cần chuẩn hóa.
         * @param matchers Các quy tắc đã biên dịch.
         * @return Chữ thay cho cả đoạn, hoặc `null` khi không quy tắc nào khớp.
         */
        fun match(paragraph: String, matchers: List<Matcher>): String? {
            if (matchers.isEmpty()) return null
            val text = normalize(paragraph)
            if (text.isEmpty()) return null
            return matchers.firstOrNull { it.regex.matches(text) }?.replacement
        }

        /**
         * Ghép các câu cùng đoạn về đúng chữ của đoạn.
         *
         * Hai câu dính liền trong đoạn (đoạn dài bị cắt giữa từ, hoặc không có khoảng trắng sau dấu câu) được ghép
         * liền; còn lại cách nhau một khoảng trắng. Nhận ra bằng vị trí của câu trong đoạn.
         *
         * @param sentences Các câu của một đoạn theo thứ tự.
         * @return Chữ của đoạn.
         */
        internal fun joinParagraph(sentences: List<TtsChunk>): String = buildString {
            sentences.forEachIndexed { index, sentence ->
                if (index > 0) {
                    val previous = sentences[index - 1]
                    val perChar = (previous.endFraction - previous.startFraction) /
                        previous.text.length.coerceAtLeast(1)
                    if (abs(sentence.startFraction - previous.endFraction) > perChar / 2) append(' ')
                }
                append(sentence.text)
            }
        }
    }
}
