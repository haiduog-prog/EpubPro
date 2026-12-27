package com.epubpro.feature.reader.ask

import com.epubpro.domain.model.CharacterVoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm thử cách hiểu câu hỏi. */
class StoryQueryTest {
    /**
     * @param query Câu hỏi đã phân tích.
     * @return Cách viết chính của các tên cần tìm.
     */
    private fun names(query: StoryQuery) = query.terms.filter { it.isName }.map { it.variants.first() }

    @Test
    fun `names and question words are told apart`() {
        assertEquals(listOf("lâm phong"), names(StoryQuery.of("Lâm Phong là ai?")))
        assertEquals(listOf("lâm phong", "tô vũ"), names(StoryQuery.of("Quan hệ giữa Lâm Phong và Tô Vũ là gì?")))
        assertEquals(listOf("tô vũ"), names(StoryQuery.of("Tại sao Tô Vũ rời đi?")))
        assertEquals(emptyList<String>(), names(StoryQuery.of("Kiếm gãy ở đâu?")))
        assertEquals(listOf("kiếm", "gãy", "kiếm gãy"), StoryQuery.of("Kiếm gãy ở đâu?").terms.map { it.variants.single() })
    }

    @Test
    fun `first and latest are understood`() {
        assertEquals(QueryFocus.FIRST, StoryQuery.of("Tô Vũ xuất hiện lần đầu ở đâu?").focus)
        assertEquals(QueryFocus.FIRST, StoryQuery.of("to vu xuat hien lan dau o dau").focus)
        assertEquals(QueryFocus.LATEST, StoryQuery.of("Lần gần nhất gặp Tô Vũ là khi nào?").focus)
        assertEquals(QueryFocus.RELEVANT, StoryQuery.of("Tô Vũ dùng vũ khí gì?").focus)
        val recent = StoryQuery.of("Chuyện gì vừa xảy ra?")
        assertTrue(recent.terms.toString(), recent.terms.isEmpty())
    }

    @Test
    fun `aliases the reader merged are searched together`() {
        val cast = listOf(CharacterVoice("Lâm Phong", listOf("Phong ca")))
        val query = StoryQuery.of("lâm phong là ai", cast = cast)

        assertEquals(listOf(listOf("lâm phong", "phong ca")), query.terms.map { it.variants })
        assertEquals(1, query.count(query.terms.single(), query.prepare("\"Phong ca!\" nàng gọi.")))
    }

    @Test
    fun `matches whole words, with or without accents`() {
        val plain = StoryQuery.of("Gặp Phong")
        val term = plain.terms.first { it.isName }
        assertEquals(0, plain.count(term, plain.prepare("Phongg và aphong")))
        assertEquals(2, plain.count(term, plain.prepare("Phong, rồi lại Phong.")))

        val folded = StoryQuery.of("thanh kiem gay")
        assertTrue(folded.terms.all { folded.count(it, folded.prepare("Đó là thanh kiếm gãy.")) == 1 })
    }

    @Test
    fun `a selection adds its names`() {
        val query = StoryQuery.of("Người này là ai?", selection = "Rồi Tô Vũ bước vào.")

        assertEquals(listOf("tô vũ"), names(query))
    }
}
