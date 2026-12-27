package com.epubpro.feature.reader.suggest

import com.epubpro.core.reader.filter.ContentSanitizer
import com.epubpro.core.storage.DismissedSuggestion
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule
import com.epubpro.domain.model.isJavaScriptCompatibleRegex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm thử gợi ý cách đọc; câu mẫu tự viết. */
class ReadingFinderTest {
    /**
     * Quét các chương mẫu.
     *
     * @param chapters Đoạn của từng chương.
     * @param preferences Quy tắc đang có.
     * @param dismissed Gợi ý đã bỏ qua.
     * @param readCount Số đoạn đã đọc của mỗi chương; `null` là đọc hết.
     * @return Gợi ý.
     */
    private fun scan(
        vararg chapters: List<String>,
        preferences: ContentFilterPreferences = ContentFilterPreferences(),
        dismissed: List<DismissedSuggestion> = emptyList(),
        readCount: Int? = null
    ): List<ReadingSuggestion> {
        val finder = ReadingFinder(preferences, dismissed)
        chapters.forEach { finder.addChapter(it, readCount ?: it.size) }
        return finder.suggestions { if (it == "龍") "Long" else null }
    }

    /**
     * Áp mọi gợi ý rồi đọc thử một câu như giọng đọc.
     *
     * @param suggestions Gợi ý cần áp dụng.
     * @param text Câu gốc.
     * @return Câu giọng đọc nhận được.
     */
    private fun spoken(suggestions: List<ReadingSuggestion>, text: String): String {
        val preferences = ContentFilterPreferences()
            .withReadingRules(suggestions.map { it to it.replacementFor(it.reading) }, keepOldRules = true)
        return ContentSanitizer.sanitize(text, preferences.forSpeech())
    }

    /**
     * Gợi ý giả để thử quy tắc của một từ.
     *
     * @param word Từ.
     * @return Gợi ý.
     */
    private fun suggestionFor(word: String) =
        ReadingSuggestion(word, word, false, "xx", null, 1, 1, ReadingKind.ABBREVIATION)

    @Test
    fun rulesNeverChangeOrdinaryWords() {
        val suggestions = listOf("AI", "VI", "DI", "INT", "STR", "KO", "SP").map(::suggestionFor)
        val story = "ai vi di int str ko sp, Ai Vi Di Int Str Ko Sp"

        assertEquals(story, spoken(suggestions, story))
        assertEquals("xx và ai", spoken(suggestions, "AI và ai"))
    }

    @Test
    fun skipsWordsTheVoiceAlreadyReadsWell() {
        val lines = listOf(
            "Hắn hỏi AI kia về HP, CEO và FBI trên TV bằng USB.",
            "Chương XIV nói về hạng SSS, SS và S của TP.HCM.",
            "Xem thêm ở trang BOSS.example.com hoặc www.example.com/MP nhé.",
            "Anh CAN và chị BAN ngồi cùng BAN tổ chức, CAN lại hỏi BAN."
        )

        assertTrue(scan(lines).isEmpty())
    }

    @Test
    fun levelBeforeANumberIsReadAsCapWithoutChangingThePage() {
        val suggestions = scan(listOf("Con sói đạt Lv.10 rồi."))

        assertEquals("cấp ", suggestions.single().reading)
        assertEquals("cấp 10, cấp 10, cấp 99", spoken(suggestions, "Lv.10, LV 10, lv99"))
        val preferences = ContentFilterPreferences()
            .withReadingRules(suggestions.map { it to it.replacementFor("cấp") }, keepOldRules = true)
        assertEquals("Lv.10", ContentSanitizer.sanitize("Lv.10", preferences.forDisplay()))
    }

    @Test
    fun findsGameWordsSlangAndUppercaseEnglish() {
        val found = scan(
            listOf("Con BOSS còn ít MP lắm, ko đánh j được.", "Cái portal mở ra, PORTAL sáng lên trước mặt hắn.")
        ).associate { it.word to it.reading }

        assertEquals(
            mapOf("BOSS" to "boss", "MP" to "em pi", "ko" to "không", "j" to "gì", "PORTAL" to "portal"),
            found
        )
    }

    @Test
    fun slangAtTheStartOfASentenceIsFoundToo() {
        val found = scan(listOf("Ko biết, hắn đáp rồi quay đi. Đc rồi.")).associate { it.word to it.reading }

        assertEquals(mapOf("Ko" to "không", "Đc" to "được"), found)
    }

    @Test
    fun unreadTextGivesNoExampleAndNoUnknownOrHanWords() {
        val chapter = listOf("Hắn mở cửa rồi đi.", "Con BOSS của ZKT, ZKT và ZKT cầm kiếm 龍 đứng chờ.")

        val found = scan(chapter, readCount = 1)

        assertEquals(listOf("BOSS"), found.map { it.word })
        assertNull(found.single().example)
    }

    @Test
    fun unknownWordsNeedThreeReadOccurrencesAndHanGetsAReading() {
        assertTrue(scan(listOf("Người của ZKT gặp ZKT.")).isEmpty())

        val found = scan(listOf("Người của ZKT gặp ZKT và ZKT.", "Hắn cầm kiếm 龍 và sách 鳳 đi."))

        assertEquals(listOf("" to "ZKT", "long" to "龍", "" to "鳳"), found.map { it.reading to it.word })
        assertEquals("Người của ZKT gặp ZKT và ZKT.", found.first().example)
    }

    @Test
    fun skipsShoutingAndUnconvertedChineseParagraphs() {
        assertTrue(scan(listOf("BOSS XUẤT HIỆN, MAU CHẠY", "他说 MP 不够了 ta")).isEmpty())
    }

    @Test
    fun skipsWordsWithARunningRuleOrDismissedBefore() {
        val rules = ContentFilterPreferences(
            true,
            listOf(ContentFilterRule(pattern = "MP", replacement = "mana", isSpeechOnly = true))
        )
        val dismissed = listOf(
            DismissedSuggestion("BOSS", isRegex = false, isReading = true),
            DismissedSuggestion("ko", isRegex = false)
        )

        val found = scan(listOf("Con BOSS còn ít MP, ko sao."), preferences = rules, dismissed = dismissed)

        assertEquals(listOf("ko"), found.map { it.word })
    }

    @Test
    fun longExamplesAreCutAroundTheWordAndPreviewUsesTheTypedReading() {
        val filler = "rất dài ".repeat(40)
        val item = scan(listOf("Câu đầu. $filler MP $filler")).single()
        val example = item.example.orEmpty()

        assertTrue(example.length <= 160 && " MP " in example)
        assertTrue(" ma na " in item.previewText("ma na"))
    }

    @Test
    fun everyRegexRunsInTheWebViewToo() {
        scan(listOf("Đạt lv 5 rồi.")).filter { it.isRegex }.forEach {
            assertTrue(isJavaScriptCompatibleRegex(it.pattern))
        }
    }

    @Test
    fun readingRulesUpdateDuplicatesAndKeepOrPauseOthers() {
        val junk = ContentFilterRule(pattern = "rác", isWholeParagraph = true)
        val old = ContentFilterRule(
            pattern = "MP", replacement = "cũ", isSpeechOnly = true, isCaseSensitive = true, isEnabled = false
        )
        val display = ContentFilterRule(pattern = "MP", replacement = "mana")
        val preferences = ContentFilterPreferences(false, listOf(junk, old, display))
        val chosen = listOf(suggestionFor("MP") to "em pi", suggestionFor("XP") to "ích pi")

        val kept = preferences.withReadingRules(chosen, keepOldRules = true)
        val paused = preferences.withReadingRules(chosen, keepOldRules = false)

        assertTrue(kept.isPronunciationEnabled)
        assertFalse(kept.isFilterEnabled)
        assertEquals(listOf("rác", "MP", "MP", "XP"), kept.rules.map { it.pattern })
        assertEquals(old.copy(replacement = "em pi", isEnabled = true), kept.rules[1])
        assertEquals(listOf(junk, display), listOf(kept.rules[0], kept.rules[2]))
        assertTrue(kept.rules.last().isSpeechOnly && kept.rules.last().isCaseSensitive)
        // Chỉ quy tắc phát âm cũ bị tắt, quy tắc đổi chữ trên trang không bị đụng tới.
        assertEquals(listOf(true, true, true, true), paused.rules.map { it.isEnabled })
        val other = ContentFilterRule(pattern = "DPS", isSpeechOnly = true)
        val withOther = ContentFilterPreferences(false, listOf(junk, other))
        assertEquals(1, withOther.rulesRevivedByEnabling(isSpeech = true))
        assertEquals(
            listOf(true, false, true, true),
            withOther.withReadingRules(chosen, keepOldRules = false).rules.map { it.isEnabled }
        )

        val loose = ContentFilterPreferences(rules = listOf(old.copy(isCaseSensitive = false)))
        assertTrue(loose.withReadingRules(chosen, keepOldRules = true).rules.first().isCaseSensitive)

        // Quy tắc "ko" cũ đang đọc đúng cả "Ko" đầu câu thì phải giữ nguyên.
        val slang = ContentFilterPreferences(rules = listOf(old.copy(pattern = "ko", isCaseSensitive = false)))
        assertFalse(
            slang.withReadingRules(listOf(suggestionFor("ko") to "không"), keepOldRules = true).rules.first().isCaseSensitive
        )
    }
}
