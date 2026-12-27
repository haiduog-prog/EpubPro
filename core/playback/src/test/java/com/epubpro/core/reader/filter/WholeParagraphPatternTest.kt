package com.epubpro.core.reader.filter

import com.epubpro.domain.model.ContentFilterRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Quy tắc cả đoạn với Regex có nhánh hoặc neo sẵn, và có chữ thay thế. */
class WholeParagraphPatternTest {

    /**
     * Tìm quy tắc khớp trọn một đoạn.
     *
     * @param pattern Regex của quy tắc.
     * @param paragraph Chữ của đoạn.
     * @return Kết quả của [WholeParagraphFilter.match].
     */
    private fun match(pattern: String, paragraph: String) = WholeParagraphFilter.match(
        paragraph,
        WholeParagraphFilter.compile(
            listOf(ContentFilterRule(pattern = pattern, replacement = "x", isRegex = true, isWholeParagraph = true))
        )
    )

    @Test
    fun alternativesAndAnchorsStillNeedTheWholeParagraph() {
        listOf("hết|còn nữa", "^(?:hết|còn nữa)$").forEach { pattern ->
            assertEquals("x", match(pattern, "Còn nữa"))
            assertEquals("x", match(pattern, "Hết"))
            assertNull(match(pattern, "Hết rồi"))
            assertNull(match(pattern, "Vẫn còn nữa"))
        }
    }
}
