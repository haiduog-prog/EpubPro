package com.epubpro.core.reader.filter

import com.epubpro.core.reader.tts.TtsSentenceSegmenter
import com.epubpro.core.reader.tts.TtsTextParser
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule
import org.junit.Assert.assertEquals
import org.junit.Test

class ContentSanitizerTest {

    /** Kiểm tra hai dòng nguồn trong EPUB bị bỏ qua trước khi phát, giữ nguyên chỉ số đoạn kế tiếp. */
    @Test
    fun sourceLinksWithHtmlSpaces_areSkippedBeforeSpeech() {
        val prefs = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf(
                ContentFilterRule(pattern = "Nguồn: http://truyenfull.xyz"),
                ContentFilterRule(pattern = "Nguồn: read.st")
            )
        )
        val html = """
            <p><b>Nguồn:</b>&nbsp;<a>http://truyenfull.xyz</a></p>
            <p>Nguồn:&#8239;<i>READ.ST</i></p>
            <p>Câu chuyện bắt đầu.</p>
            <p>Nguồn: readXst</p>
        """.trimIndent()
        val chunks = TtsSentenceSegmenter.segment(TtsTextParser.parseHtmlToChunks(html))
        val audible = chunks.map { it.paragraphIndex to ContentSanitizer.sanitize(it.text, prefs) }
            .filter { it.second.isNotBlank() }

        assertEquals(listOf(2 to "Câu chuyện bắt đầu.", 3 to "Nguồn: readXst"), audible)
    }

    /** Quy tắc thường khớp khoảng trắng hiển thị trong sách và giữ nguyên nội dung thay thế. */
    @Test
    fun literalPhrase_matchesNonBreakingAndRepeatedSpacesInEitherDirection() {
        val prefs = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf(ContentFilterRule(pattern = "tu\u00a0sĩ", replacement = "pháp $1"))
        )
        val text = "Tu sĩ, tu \n  sĩ, TU\u202fSĨ, tusi, tu sĩquan."
        assertEquals("pháp $1, pháp $1, pháp $1, tusi, tu sĩquan.", ContentSanitizer.sanitize(text, prefs))
    }

    @Test
    fun sanitize_disabledFilter_returnsOriginalText() {
        val prefs = ContentFilterPreferences(
            isFilterEnabled = false,
            rules = listOf(ContentFilterRule(pattern = "xấu"))
        )
        val input = "Đây là một từ xấu trong đoạn văn."
        val result = ContentSanitizer.sanitize(input, prefs)
        assertEquals(input, result)
    }

    @Test
    fun sanitize_plainWordsCaseInsensitive_removesWordsAndNormalizesSpace() {
        val prefs = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf(
                ContentFilterRule(pattern = "Xấu"),
                ContentFilterRule(pattern = "quảng cáo")
            )
        )
        val input = "Đoạn văn có từ XẤU và chứa Quảng Cáo của trang web."
        val result = ContentSanitizer.sanitize(input, prefs)
        assertEquals("Đoạn văn có từ và chứa của trang web.", result)
    }

    @Test
    fun sanitize_regexRule_removesMatchingPattern() {
        val prefs = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf(
                ContentFilterRule(pattern = "www\\.[a-z0-9]+\\.com", isRegex = true)
            )
        )
        val input = "Mời ghé thăm www.abc123.com để biết thêm chi tiết."
        val result = ContentSanitizer.sanitize(input, prefs)
        assertEquals("Mời ghé thăm để biết thêm chi tiết.", result)
    }

    @Test
    fun sanitize_invalidRegexRule_skipsInvalidRuleGracefully() {
        val prefs = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf(
                ContentFilterRule(pattern = "[a-z", isRegex = true), // Lỗi cú pháp Regex (thiếu ])
                ContentFilterRule(pattern = "bài viết")
            )
        )
        val input = "Đây là bài viết hay."
        val result = ContentSanitizer.sanitize(input, prefs)
        assertEquals("Đây là hay.", result)
    }

    @Test
    fun sanitize_textReplacement_replacesWithNewText() {
        val prefs = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf(
                ContentFilterRule(pattern = "tu sĩ", replacement = "pháp sư"),
                ContentFilterRule(pattern = "câu này rất dài và phức tạp", replacement = "câu ngắn")
            )
        )
        val input = "Vị Tu Sĩ nói rằng câu này rất dài và phức tạp trong sách."
        val result = ContentSanitizer.sanitize(input, prefs)
        assertEquals("Vị pháp sư nói rằng câu ngắn trong sách.", result)
    }

    @Test
    fun sanitize_mixedReplacementAndDeletion_appliesAllRulesCorrectly() {
        val prefs = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf(
                ContentFilterRule(pattern = "quảng cáo", replacement = ""), // Xóa
                ContentFilterRule(pattern = "ba", replacement = "bố") // Thay thế
            )
        )
        val input = "Đây là quảng cáo của ba tôi."
        val result = ContentSanitizer.sanitize(input, prefs)
        assertEquals("Đây là của bố tôi.", result)
    }

    @Test
    fun sanitize_replacementWithSpecialTokens_treatsAsLiteral() {
        val prefs = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf(
                ContentFilterRule(pattern = "giá tiền", replacement = "$100 USD"),
                ContentFilterRule(pattern = "kí hiệu", replacement = "$& hoặc $1")
            )
        )
        val input = "Sách có giá tiền và kí hiệu đặc biệt."
        val result = ContentSanitizer.sanitize(input, prefs)
        assertEquals("Sách có $100 USD và $& hoặc $1 đặc biệt.", result)
    }

    /** Giữ nguyên từ dài có chứa mẫu thay thế bên trong. */
    @Test
    fun sanitize_plainRule_doesNotMatchInsideAnotherWord() {
        val prefs = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf(ContentFilterRule(pattern = "hạc", replacement = "sếu"))
        )
        val input = "Giá vé là 500 linh thạch, gặp một con Hạc trắng."
        val result = ContentSanitizer.sanitize(input, prefs)
        assertEquals("Giá vé là 500 linh thạch, gặp một con sếu trắng.", result)
    }

    /** Cho phép xóa nhãn sát văn bản khi mẫu đã có dấu phân cách. */
    @Test
    fun sanitize_plainRuleEndingWithPunctuation_stillMatchesNextToLetters() {
        val prefs = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf(ContentFilterRule(pattern = "[quảng cáo]"))
        )
        val input = "Chương mới[QUẢNG CÁO]đọc tiếp."
        val result = ContentSanitizer.sanitize(input, prefs)
        assertEquals("Chương mớiđọc tiếp.", result)
    }

    /** Giữ nguyên chữ có dấu tổ hợp khi mẫu chỉ khớp phần chữ cái. */
    @Test
    fun sanitize_plainRule_doesNotSplitDecomposedVietnameseLetter() {
        val prefs = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf(ContentFilterRule(pattern = "ha", replacement = "X"))
        )
        // "hạ" ở dạng NFD: chữ "a" theo sau là dấu nặng tổ hợp U+0323, không được coi là hết từ.
        val decomposed = "ha\u0323 ha"
        val result = ContentSanitizer.sanitize(decomposed, prefs)
        assertEquals("ha\u0323 X", result)
    }

    /** Kiểm tra ràng buộc ở đầu và cuối mẫu có chữ hoặc dấu câu. */
    @Test
    fun literalWordPattern_onlyGuardsSidesThatAreWordCharacters() {
        assertEquals(
            "(?<![\\p{L}\\p{M}\\p{N}_])\\Qhạc\\E(?![\\p{L}\\p{M}\\p{N}_])",
            ContentSanitizer.literalWordPattern("hạc")
        )
        assertEquals("\\Q[x]\\E", ContentSanitizer.literalWordPattern("[x]"))
        assertEquals("\\Q\\E", ContentSanitizer.literalWordPattern(""))
    }

    /** Không thay một phần từ khi mẫu là số La Mã hoặc chữ Hán ngoài BMP. */
    @Test
    fun sanitize_unicodeWordBoundaries() {
        val prefs = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf(
                ContentFilterRule(pattern = "Ⅳ", replacement = "4"),
                ContentFilterRule(pattern = "𠀀", replacement = "X")
            )
        )
        assertEquals("aⅣ 4 𠀀b X", ContentSanitizer.sanitize("aⅣ Ⅳ 𠀀b 𠀀", prefs))
    }

    /** Quy tắc chỉ dành cho giọng đọc không đụng tới chữ trên trang và áp dụng sau quy tắc đổi chữ. */
    @Test
    fun speechOnlyRules_changeSpokenTextButNotShownText() {
        val prefs = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf(
                ContentFilterRule(pattern = "HP", replacement = "hát pê", isSpeechOnly = true),
                ContentFilterRule(pattern = "máu", replacement = "HP")
            )
        )

        val shown = ContentSanitizer.sanitize("Hắn mất nửa máu.", prefs.forDisplay())

        assertEquals("Hắn mất nửa HP.", shown)
        assertEquals("Hắn mất nửa hát pê.", ContentSanitizer.sanitize(shown, prefs.forSpeech()))
    }

    /** Đổi nội dung quy tắc (cùng id) phải có hiệu lực ngay dù regex đã được nhớ. */
    @Test
    fun cachedRules_followEveryChange() {
        val rule = ContentFilterRule(id = "r", pattern = "máu", replacement = "HP")
        fun spoken(vararg rules: ContentFilterRule) =
            ContentSanitizer.sanitize("Hắn  mất máu.", ContentFilterPreferences(true, rules.toList()))

        assertEquals("Hắn mất HP.", spoken(rule))
        assertEquals("Hắn mất khí.", spoken(rule.copy(replacement = "khí")))
        assertEquals("Hắn  mất máu.", spoken(rule.copy(isEnabled = false)))
        assertEquals("Hắn mất HP.", spoken(rule))
    }

    /** Hai cấu hình xen kẽ và nhiều cấu hình hơn sức chứa vẫn cho kết quả đúng. */
    @Test
    fun cachedRules_alternatingConfigurations() {
        val prefs = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf(
                ContentFilterRule(pattern = "HP", replacement = "hát pê", isSpeechOnly = true),
                ContentFilterRule(pattern = "máu", replacement = "HP"),
                ContentFilterRule(pattern = "(", isRegex = true)
            )
        )

        repeat(3) { round ->
            assertEquals("mất HP", ContentSanitizer.sanitize("mất máu", prefs.forDisplay()))
            assertEquals("mất hát pê", ContentSanitizer.sanitize("mất HP", prefs.forSpeech()))
            repeat(6) { index ->
                val other = ContentFilterPreferences(true, listOf(ContentFilterRule(pattern = "a$index", replacement = "$round")))
                assertEquals("$round", ContentSanitizer.sanitize("a$index", other))
            }
        }
    }
}
