package com.epubpro.core.reader.tts

import com.epubpro.domain.model.TtsChunk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TtsSentenceSegmenterTest {

    @Test
    fun segment_preservesParagraphAndAssignsStableSentenceIds() {
        val chunks = listOf(
            TtsChunk(7, 3, "Câu thứ nhất. Câu thứ hai!"),
            TtsChunk(8, 4, "Đoạn tiếp theo?")
        )

        val result = TtsSentenceSegmenter.segment(chunks)

        assertEquals(listOf(0, 1, 2), result.map { it.id })
        assertEquals(listOf(3, 3, 4), result.map { it.paragraphIndex })
        assertTrue(result[0].text.endsWith('.'))
        assertTrue(result[1].text.endsWith('!'))
    }

    /** Vị trí của câu trong đoạn phải trỏ đúng chữ, kể cả khi đoạn dài đã bị cắt thành nhiều phần. */
    @Test
    fun segment_locatesEachSentenceInsideItsParagraph() {
        val paragraph = List(30) { "Đây là câu thứ $it của một đoạn rất dài." }.joinToString(" ")
        val parsed = TtsTextParser.parseHtmlToChunks("<html><body><p>$paragraph</p><p>Đoạn ngắn.</p></body></html>")

        val sentences = TtsSentenceSegmenter.segment(parsed)

        assertTrue(parsed.size > 2)
        sentences.filter { it.paragraphIndex == 0 }.forEach { sentence ->
            val start = Math.round(sentence.startFraction * paragraph.length)
            val end = Math.round(sentence.endFraction * paragraph.length)
            assertEquals(sentence.text, paragraph.substring(start, end))
        }
        assertEquals(0f, sentences.last().startFraction)
        assertEquals(1f, sentences.last().endFraction)
    }

    @Test
    fun splitSentences_returnsNormalizedTextWhenThereIsNoPunctuation() {
        assertEquals(
            listOf("Một câu không có dấu kết thúc"),
            TtsSentenceSegmenter.splitSentences("  Một câu   không có dấu kết thúc  ")
        )
    }
}
