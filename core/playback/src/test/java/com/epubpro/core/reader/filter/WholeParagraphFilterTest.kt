package com.epubpro.core.reader.filter

import com.epubpro.core.reader.tts.TtsSentenceSegmenter
import com.epubpro.core.reader.tts.TtsTextParser
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule
import org.junit.Assert.assertEquals
import org.junit.Test
import java.text.Normalizer

/**
 * Lọc cả đoạn phía giọng đọc. Cùng bộ câu với `ContentFilterWebViewTest.filtersWholeParagraphsLikeTheSpeechSide`
 * (phía trang), sửa bên này thì sửa cả bên kia.
 */
class WholeParagraphFilterTest {

    private val junk = "Mời các bạn ghé nhóm. Nhớ đề cử nhé! Cảm ơn."
    private val longJunk = "Truyện đăng ở trang mẫu, mời bạn đọc ghé thăm. ".repeat(9).trim()
    private val unbroken = "x".repeat(600)

    private val rules = ContentFilterPreferences(
        isFilterEnabled = true,
        rules = listOf("Cảm ơn", junk, longJunk, unbroken, "Hết.Còn nữa")
            .map { ContentFilterRule(pattern = it, isWholeParagraph = true) } +
            ContentFilterRule(pattern = """Chương \d+ đã hết\.""", isRegex = true, isWholeParagraph = true)
    )

    /**
     * Lọc một chương như giọng đọc và gom chữ còn lại theo đoạn.
     *
     * @param html HTML chương.
     * @param preferences Quy tắc.
     * @return Chữ còn lại của từng đoạn.
     */
    private fun filtered(html: String, preferences: ContentFilterPreferences = rules): List<String> {
        val chunks = TtsSentenceSegmenter.segment(TtsTextParser.parseHtmlToChunks(html))
        val whole = WholeParagraphFilter(chunks, preferences)
        return chunks.indices
            .groupBy { chunks[it].paragraphIndex }
            .values
            .map { indices ->
                indices.map { whole.textFor(it) ?: ContentSanitizer.sanitize(chunks[it].text, preferences) }
                    .filter { it.isNotEmpty() }
                    .joinToString(" ")
            }
    }

    @Test
    fun removesOnlyParagraphsThatMatchAsAWhole() {
        val nfd = Normalizer.normalize("Cảm ơn", Normalizer.Form.NFD)
        val result = filtered(
            listOf(
                "Cảm ơn",
                "Cảm ơn ngươi đã tới.",
                "Hắn đứng dậy. Cảm ơn.",
                junk,
                "Mời&nbsp;các bạn ghé&#160;nhóm.  Nhớ đề cử nhé! Cảm ơn.",
                nfd,
                "Mời các bạn ghé nhóm.<br/>Nhớ đề cử nhé!<br/>Cảm ơn.",
                longJunk,
                "$longJunk Hắn đọc xong.",
                unbroken,
                "Hết.Còn nữa",
                "CHƯƠNG 12 đã hết.",
                "Chương mười đã hết."
            ).joinToString("") { "<p>$it</p>" }
        )

        assertEquals(
            listOf(
                "",
                "Cảm ơn ngươi đã tới.",
                "Hắn đứng dậy. Cảm ơn.",
                "",
                "",
                "",
                "",
                "",
                "$longJunk Hắn đọc xong.",
                "",
                "",
                "",
                "Chương mười đã hết."
            ),
            result
        )
    }

    @Test
    fun comparesTheOriginalParagraphBeforeOtherRules() {
        val preferences = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf(
                ContentFilterRule(pattern = "nhé", replacement = "nha"),
                ContentFilterRule(pattern = "Đề cử nhé", isWholeParagraph = true)
            )
        )

        assertEquals(listOf("", "Vui nha"), filtered("<p>Đề cử nhé</p><p>Vui nhé</p>", preferences))
    }

    @Test
    fun speechOnlyWholeRulesSkipTheParagraphOnlyWhenReading() {
        val preferences = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf(ContentFilterRule(pattern = "Cảm ơn", isSpeechOnly = true, isWholeParagraph = true))
        )

        assertEquals(listOf("Cảm ơn"), filtered("<p>Cảm ơn</p>", preferences.forDisplay()))
        assertEquals(listOf(""), filtered("<p>Cảm ơn</p>", preferences.forSpeech()))
    }

    @Test
    fun doesNothingWhileTheFilterIsOff() {
        assertEquals(listOf("Cảm ơn"), filtered("<p>Cảm ơn</p>", rules.copy(isFilterEnabled = false)))
    }

    @Test
    fun caseSensitiveRulesLeaveOtherCasesAlone() {
        val preferences = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf("AI" to "ây ai", "VI" to "vê i", "DI" to "đi ai").map { (pattern, spoken) ->
                ContentFilterRule(pattern = pattern, replacement = spoken, isCaseSensitive = true)
            }
        )

        assertEquals(
            "ây ai và ai; vê i hay vi; đi ai, di",
            ContentSanitizer.sanitize("AI và ai; VI hay vi; DI, di", preferences)
        )
        val combined = checkNotNull(ContentSanitizer.compileCombinedRegex(preferences))
        assertEquals(listOf("AI"), combined.findAll("ai AI Ai").map { it.value }.toList())
    }

    @Test
    fun caseSensitiveWholeParagraphMatchesExactCaseOnly() {
        val preferences = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf(ContentFilterRule(pattern = "HẾT", isCaseSensitive = true, isWholeParagraph = true))
        )

        assertEquals(listOf("", "Hết"), filtered("<p>HẾT</p><p>Hết</p>", preferences))
    }
}
