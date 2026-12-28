package com.epubpro.core.reader.tts

import com.epubpro.core.reader.filter.ContentSanitizer
import com.epubpro.core.reader.filter.SpokenTextCleaner
import com.epubpro.core.reader.filter.WholeParagraphFilter
import com.epubpro.domain.model.CharacterVoice
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ReadRange
import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.model.TtsSettings

/**
 * Một câu thật trong chương có chứa từ đang sửa cách đọc, kèm các câu quanh nó để giữ đúng giọng nhân vật.
 *
 * @property shown Câu như trên trang.
 * @property match Chỗ của từ đang sửa trong [shown].
 * @param chunks Các câu của đoạn liền trước và của đoạn chứa câu, chưa qua bộ lọc.
 * @param index Vị trí câu trong [chunks].
 */
class ReadingSample private constructor(
    val shown: String,
    val match: IntRange,
    private val chunks: List<TtsChunk>,
    private val index: Int
) {
    /**
     * Chuẩn bị câu cho máy đọc theo đúng cách nghe sách: lọc chữ, đổi cách phát âm, chia giọng lời thoại.
     *
     * @param preferences Quy tắc cần thử, gồm cả quy tắc chưa lưu.
     * @param bookId ID sách, để tính cách đọc riêng của sách.
     * @param settings Cài đặt giọng của sách.
     * @param cast Các nhân vật có giọng dùng được.
     * @return Câu để đọc, hoặc `null` khi với các quy tắc này không còn gì để đọc.
     */
    fun toSpeech(
        preferences: ContentFilterPreferences,
        bookId: String,
        settings: TtsSettings,
        cast: List<CharacterVoice>
    ): TtsChunk? {
        val displayRules = preferences.forDisplay()
        val speechRules = preferences.forSpeech(bookId)
        val display = WholeParagraphFilter(chunks, displayRules)
        val shownTexts = chunks.indices.map { display.textFor(it) ?: ContentSanitizer.sanitize(chunks[it].text, displayRules) }
        val replaced = WholeParagraphFilter(chunks, speechRules).textFor(index)
        val spoken = SpokenTextCleaner.clean(replaced ?: ContentSanitizer.sanitize(shownTexts[index], speechRules))
        if (spoken.isEmpty()) return null
        val start = chunks.indexOfFirst { it.paragraphIndex == chunks[index].paragraphIndex }
        val parts = if (replaced != null) {
            emptyList()
        } else {
            SpeechPlanner.plan(
                sentences = shownTexts.drop(start),
                index = index - start,
                previousParagraph = shownTexts.take(start),
                settings = settings,
                cast = cast,
                speak = { ContentSanitizer.sanitize(it, speechRules) }
            )
        }
        return chunks[index].copy(text = spoken, parts = parts)
    }

    companion object {
        /**
         * Tìm câu chứa một từ, ưu tiên từ chỗ đang đọc trở đi vì đó là chỗ vừa bôi đen; không có thì tìm từ đầu chương.
         *
         * @param chunks Các câu của chương, chưa qua bộ lọc.
         * @param word Từ nguyên văn đang sửa.
         * @param preferences Quy tắc đang dùng, để so với chữ trên trang.
         * @param from Chỗ bắt đầu trang, theo [ReadRange.position].
         * @return Câu tìm được, hoặc `null` khi chương không có từ này trong một câu trọn vẹn.
         */
        fun find(
            chunks: List<TtsChunk>,
            word: String,
            preferences: ContentFilterPreferences,
            from: Double
        ): ReadingSample? {
            if (word.isBlank()) return null
            val regex = Regex(ContentSanitizer.literalWordPattern(word.trim()), RegexOption.IGNORE_CASE)
            val rules = preferences.forDisplay()
            val whole = WholeParagraphFilter(chunks, rules)
            val firstOnPage = chunks.indexOfFirst { ReadRange.position(it.paragraphIndex, it.endFraction) > from }
                .coerceAtLeast(0)
            return ((firstOnPage..chunks.lastIndex) + (0 until firstOnPage)).firstNotNullOfOrNull { index ->
                val shown = whole.textFor(index) ?: ContentSanitizer.sanitize(chunks[index].text, rules)
                regex.find(shown)?.let { of(chunks, index, shown, it.range) }
            }
        }

        /**
         * Cắt lấy đoạn chứa câu và đoạn liền trước, đủ để biết ai đang nói.
         *
         * @param chunks Các câu của chương.
         * @param index Vị trí câu.
         * @param shown Câu như trên trang.
         * @param match Chỗ của từ đang sửa.
         * @return Câu mẫu.
         */
        private fun of(chunks: List<TtsChunk>, index: Int, shown: String, match: IntRange): ReadingSample {
            var start = index
            while (start > 0 && chunks[start - 1].paragraphIndex == chunks[index].paragraphIndex) start--
            var end = index + 1
            while (end < chunks.size && chunks[end].paragraphIndex == chunks[index].paragraphIndex) end++
            var previous = start
            while (previous > 0 && chunks[previous - 1].paragraphIndex == chunks[start - 1].paragraphIndex) previous--
            return ReadingSample(shown, match, chunks.subList(previous, end).toList(), index - previous)
        }
    }
}
