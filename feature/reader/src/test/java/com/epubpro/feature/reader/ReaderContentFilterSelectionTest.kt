package com.epubpro.feature.reader

import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderContentFilterSelectionTest {

    /** Kiểm tra selection mới tạo rule literal đã bật và tự động bật content filter. */
    @Test
    fun selectedText_addsEnabledLiteralRuleAndEnablesFilter() {
        val original = ContentFilterPreferences()

        val updated = original.withEnabledLiteralRule("  quảng cáo  ")

        assertTrue(updated.isFilterEnabled)
        assertEquals(1, updated.rules.size)
        assertEquals("quảng cáo", updated.rules.single().pattern)
        assertFalse(updated.rules.single().isRegex)
        assertTrue(updated.rules.single().isEnabled)
    }

    /** Kiểm tra rule literal trùng đang tắt được bật lại mà không tạo bản ghi mới. */
    @Test
    fun existingDisabledLiteralRule_isReenabledWithoutCreatingDuplicate() {
        val existingRule = ContentFilterRule(
            id = "existing-rule",
            pattern = "Quảng Cáo",
            isEnabled = false
        )
        val original = ContentFilterPreferences(
            isFilterEnabled = false,
            rules = listOf(existingRule)
        )

        val updated = original.withEnabledLiteralRule("quảng cáo")

        assertTrue(updated.isFilterEnabled)
        assertEquals(1, updated.rules.size)
        assertEquals("existing-rule", updated.rules.single().id)
        assertTrue(updated.rules.single().isEnabled)
    }

    /** Kiểm tra selection chỉ có khoảng trắng không làm thay đổi cấu hình hiện tại. */
    @Test
    fun blankSelectedText_keepsPreferencesUnchanged() {
        val original = ContentFilterPreferences(
            isFilterEnabled = false,
            rules = listOf(ContentFilterRule(pattern = "đã có"))
        )

        val updated = original.withEnabledLiteralRule("   ")

        assertSame(original, updated)
    }

    /** Kiểm tra thêm quy tắc thay thế với replacement kích hoạt filter và lưu replacement. */
    @Test
    fun replaceRule_addsRuleWithReplacementAndEnablesFilter() {
        val original = ContentFilterPreferences()

        val updated = original.withEnabledReplaceRule(
            pattern = "tu sĩ",
            replacement = "pháp sư",
            isRegex = false
        )

        assertTrue(updated.isFilterEnabled)
        assertEquals(1, updated.rules.size)
        val rule = updated.rules.single()
        assertEquals("tu sĩ", rule.pattern)
        assertEquals("pháp sư", rule.replacement)
        assertFalse(rule.isRegex)
        assertTrue(rule.isEnabled)
    }

    /** Kiểm tra cập nhật quy tắc trùng lặp đã có sẵn. */
    @Test
    fun existingDisabledReplaceRule_isUpdatedAndReenabled() {
        val existingRule = ContentFilterRule(
            id = "rule-1",
            pattern = "tu sĩ",
            replacement = "",
            isEnabled = false
        )
        val original = ContentFilterPreferences(
            isFilterEnabled = false,
            rules = listOf(existingRule)
        )

        val updated = original.withEnabledReplaceRule(
            pattern = "Tu Sĩ",
            replacement = "pháp sư",
            isRegex = false
        )

        assertTrue(updated.isFilterEnabled)
        assertEquals(1, updated.rules.size)
        val rule = updated.rules.single()
        assertEquals("rule-1", rule.id)
        assertEquals("pháp sư", rule.replacement)
        assertTrue(rule.isEnabled)
    }

    /** Sửa cách phát âm của một từ không được ghi đè quy tắc đang đổi chữ của từ đó. */
    @Test
    fun speechOnlyRule_isKeptApartFromTextRule() {
        val original = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf(ContentFilterRule(id = "text", pattern = "HP", replacement = "máu"))
        )

        val added = original.withEnabledReplaceRule("HP", "hát pê", isSpeechOnly = true)
        val updated = added.withEnabledReplaceRule("hp", "hát pi", isSpeechOnly = true)

        assertEquals(listOf("máu", "hát pi"), updated.rules.map { it.replacement })
        assertEquals(original.rules, updated.forDisplay().rules)
        assertEquals("hát pi", updated.forSpeech().rules.single().replacement)
    }

    /** Kiểm tra quy tắc Regex sai cú pháp không làm thay đổi preferences. */
    @Test
    fun invalidRegexReplaceRule_keepsPreferencesUnchanged() {
        val original = ContentFilterPreferences(
            isFilterEnabled = false,
            rules = emptyList()
        )

        val updated = original.withEnabledReplaceRule(
            pattern = "[invalid-regex",
            replacement = "test",
            isRegex = true
        )

        assertSame(original, updated)
    }

    /** Kiểm tra cú pháp Regex chỉ có trên Java không được lưu để tránh lệch với WebView. */
    @Test
    fun javaOnlyRegex_keepsPreferencesUnchanged() {
        val original = ContentFilterPreferences()

        val updated = original.withEnabledReplaceRule(
            pattern = "(?s)a",
            replacement = "b",
            isRegex = true
        )

        assertSame(original, updated)
    }
}
