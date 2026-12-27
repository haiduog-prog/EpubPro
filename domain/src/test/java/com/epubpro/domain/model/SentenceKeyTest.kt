package com.epubpro.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SentenceKeyTest {
    private val sentences = listOf(
        "\"Được.\"",
        "Hắn gật đầu rồi bước ra khỏi cửa thành phía đông trong đêm tối.",
        "\"Được.\"",
        "Nàng mỉm cười nhìn theo bóng lưng của hắn thật lâu.",
        "..."
    )

    @Test
    fun `the same sentence is found after paragraphs shift`() {
        val key = requireNotNull(SentenceKey.of(sentences, 3))
        val shifted = listOf("Chương 5", "Quảng cáo") + sentences
        assertEquals(5, SentenceKey.find(shifted, key, near = 3))
    }

    @Test
    fun `short identical sentences are told apart by what follows`() {
        assertNotEquals(SentenceKey.of(sentences, 0), SentenceKey.of(sentences, 2))
        assertEquals(2, SentenceKey.find(sentences, requireNotNull(SentenceKey.of(sentences, 2)), near = 0))
    }

    @Test
    fun `punctuation case and unicode form do not matter`() {
        val typed = listOf("Hắn gật đầu, rồi bước ra khỏi cửa thành phía Đông trong đêm tối!")
        val decomposed = java.text.Normalizer.normalize(typed[0], java.text.Normalizer.Form.NFD)
        assertEquals(SentenceKey.of(sentences, 1), SentenceKey.of(typed, 0))
        assertEquals(SentenceKey.of(typed, 0), SentenceKey.of(listOf(decomposed), 0))
    }

    @Test
    fun `repeated text resolves to the nearest one`() {
        val same = List(5) { "Một câu dài lặp lại y hệt nhau trong toàn bộ chương này đó." }
        assertEquals(3, SentenceKey.find(same, requireNotNull(SentenceKey.of(same, 0)), near = 3))
    }

    @Test
    fun `no letters or out of range has no key`() {
        assertNull(SentenceKey.of(sentences, 4))
        assertNull(SentenceKey.of(sentences, 9))
        assertNull(SentenceKey.find(sentences, "khong-co", near = 1))
    }
}
