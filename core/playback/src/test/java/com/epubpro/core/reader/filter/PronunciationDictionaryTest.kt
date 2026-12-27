package com.epubpro.core.reader.filter

import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule
import org.junit.Assert.assertEquals
import org.junit.Test

/** Kiểm thử từ điển phát âm: phạm vi theo sách, từ dài thắng từ ngắn, không thay dây chuyền. */
class PronunciationDictionaryTest {

    /**
     * Tạo một cách đọc.
     *
     * @param pattern Từ gốc.
     * @param reading Cách đọc.
     * @param bookId Sách dùng cách đọc này, `null` là mọi sách.
     * @return Quy tắc phát âm.
     */
    private fun reading(pattern: String, reading: String, bookId: String? = null) =
        ContentFilterRule(pattern = pattern, replacement = reading, isSpeechOnly = true, bookId = bookId)

    /**
     * Áp từ điển như khi nghe sách.
     *
     * @param text Chữ hiển thị.
     * @param bookId Sách đang nghe.
     * @param rules Các quy tắc.
     * @return Chữ sẽ đọc.
     */
    private fun spoken(text: String, bookId: String?, vararg rules: ContentFilterRule): String =
        ContentSanitizer.sanitize(
            text,
            ContentFilterPreferences(isPronunciationEnabled = true, rules = rules.toList()).forSpeech(bookId)
        )

    @Test
    fun longerPhraseWinsWhateverTheOrder() {
        val short = reading("NPC", "en pi xi")
        val long = reading("NPC trưởng", "trưởng nhân vật")

        listOf(arrayOf(short, long), arrayOf(long, short)).forEach { rules ->
            assertEquals("Gặp trưởng nhân vật và en pi xi.", spoken("Gặp NPC trưởng và NPC.", null, *rules))
        }
    }

    @Test
    fun replacedTextIsNotReplacedAgain() {
        assertEquals("B C", spoken("A B", null, reading("A", "B"), reading("B", "C")))
        assertEquals("B A", spoken("A B", null, reading("A", "B"), reading("B", "A")))
    }

    @Test
    fun bookReadingWinsAndStaysInItsBook() {
        val shared = reading("Klein Moretti", "Clai Mô rét ti")
        val own = reading("Klein", "Kờ lai", bookId = "a")

        assertEquals("Kờ lai Moretti", spoken("Klein Moretti", "a", shared, own))
        assertEquals("Clai Mô rét ti", spoken("Klein Moretti", "b", shared, own))
        assertEquals("Klein", spoken("Klein", null, shared, own))
    }

    @Test
    fun regexReadingStillWorksNextToWords() {
        val level = ContentFilterRule(
            pattern = "Lv ?(?=[0-9])", replacement = "cấp ", isRegex = true, isSpeechOnly = true
        )
        assertEquals("Hắn cấp 9, hát pê đầy.", spoken("Hắn Lv9, HP đầy.", null, level, reading("HP", "hát pê")))
        assertEquals("", spoken("HP", null, reading("HP", "")))
    }

    @Test
    fun twoSwitchesWorkIndependently() {
        val rules = listOf(ContentFilterRule(pattern = "máu", replacement = "HP"), reading("HP", "hát pê"))
        fun texts(filter: Boolean, pronunciation: Boolean): Pair<String, String> {
            val preferences = ContentFilterPreferences(filter, rules, pronunciation)
            val shown = ContentSanitizer.sanitize("mất máu, còn HP", preferences.forDisplay())
            return shown to ContentSanitizer.sanitize(shown, preferences.forSpeech("a"))
        }

        assertEquals("mất HP, còn HP" to "mất hát pê, còn hát pê", texts(filter = true, pronunciation = true))
        assertEquals("mất HP, còn HP" to "mất HP, còn HP", texts(filter = true, pronunciation = false))
        assertEquals("mất máu, còn HP" to "mất máu, còn hát pê", texts(filter = false, pronunciation = true))
        assertEquals("mất máu, còn HP" to "mất máu, còn HP", texts(filter = false, pronunciation = false))
    }

    @Test
    fun pronunciationSwitchDoesNotChangeTheDisplayedPart() {
        val preferences = ContentFilterPreferences(true, listOf(reading("HP", "hát pê")))
        assertEquals(preferences.forDisplay(), preferences.copy(isPronunciationEnabled = false).forDisplay())
    }
}
