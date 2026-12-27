package com.epubpro.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentFilterRulesTest {
    private fun reading(word: String, reading: String, bookId: String? = null) =
        ContentFilterRule(pattern = word, replacement = reading, isSpeechOnly = true, bookId = bookId)

    @Test
    fun `find looks only inside the asked scope`() {
        val book = reading("Klein", "Clai", "a")
        val prefs = ContentFilterPreferences(rules = listOf(book))

        assertEquals(book, prefs.findReplaceRule(" klein ", isRegex = false, isSpeechOnly = true, bookId = "a"))
        assertNull(prefs.findReplaceRule("Klein", isRegex = false, isSpeechOnly = true, bookId = null))
        assertNull(prefs.findReplaceRule("Klein", isRegex = false, isSpeechOnly = false, bookId = "a"))
    }

    @Test
    fun `copying a story keeps the readings the downloaded book already has`() {
        val prefs = ContentFilterPreferences(
            rules = listOf(reading("Klein", "Clai", "web"), reading("HP", "hát pê", "web"), reading("klein", "Clen", "book"))
        )

        val copied = prefs.withBookRulesCopied("web", "book")

        assertEquals(listOf("klein" to "Clen", "HP" to "hát pê"),
            copied.rules.filter { it.bookId == "book" }.map { it.pattern to it.replacement })
        assertEquals(copied.rules.size, copied.rules.map { it.id }.toSet().size)
        assertSame(copied, copied.withBookRulesCopied("web", "book"))
    }

    @Test
    fun `importing adds new words and changes known ones once`() {
        val prefs = ContentFilterPreferences(rules = listOf(reading("Klein", "Clai"), reading("HP", "hát pê")))

        val result = prefs.withImported(
            listOf(reading("klein", "Clen"), reading("klein", "Clên"), reading("HP", "hát pê"), reading("MP", "em pê"))
        )

        assertEquals(1, result.added)
        assertEquals(1, result.updated)
        assertTrue(result.preferences.isPronunciationEnabled)
        assertEquals(listOf("Clên", "hát pê", "em pê"), result.preferences.rules.map { it.replacement })
        assertEquals(prefs.rules[0].id, result.preferences.rules[0].id)
    }
}
