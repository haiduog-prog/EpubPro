package com.epubpro.core.storage

import com.epubpro.domain.model.ContentFilterRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PronunciationFileTest {

    @Test
    fun `an exported file keeps every option and skips books this phone lacks`() {
        val rules = listOf(
            ContentFilterRule(pattern = "AI", replacement = "ây ai", isSpeechOnly = true, isCaseSensitive = true),
            ContentFilterRule(pattern = "\\d+x", replacement = "", isRegex = true, isSpeechOnly = true, isEnabled = false),
            ContentFilterRule(pattern = "Klein", replacement = "Clai", isSpeechOnly = true, bookId = "a"),
            ContentFilterRule(pattern = "Leo", replacement = "Lê ô", isSpeechOnly = true, bookId = "gone"),
            ContentFilterRule(pattern = "quảng cáo")
        )

        val read = PronunciationFile.decode(PronunciationFile.encode(rules)) { it == "a" }!!

        assertEquals(1, read.skipped)
        assertEquals(rules.take(3), read.rules.mapIndexed { index, rule -> rule.copy(id = rules[index].id) })
    }

    @Test
    fun `a hand written list accepts equals or tab and skips broken lines`() {
        val read = PronunciationFile.decode("\uFEFF# tên riêng\nKlein = Clai\r\nHP\that pê\n\nkhông có dấu\nMP=\n") { false }!!

        assertEquals(listOf("Klein" to "Clai", "HP" to "hat pê"), read.rules.map { it.pattern to it.replacement })
        assertEquals(2, read.skipped)
    }

    @Test
    fun `other files are refused`() {
        listOf("", "{\"app\":\"x\"}", "{hỏng", "chỉ là một đoạn văn", "[1,2]").forEach {
            assertNull(it, PronunciationFile.decode(it) { true })
        }
    }
}
