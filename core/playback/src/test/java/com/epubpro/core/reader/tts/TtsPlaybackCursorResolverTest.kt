package com.epubpro.core.reader.tts

import com.epubpro.domain.model.BookPoint
import com.epubpro.domain.model.SentenceKey
import com.epubpro.domain.model.TtsChunk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TtsPlaybackCursorResolverTest {

    private val chunks = listOf(
        TtsChunk(id = 0, paragraphIndex = 2, text = "A"),
        TtsChunk(id = 1, paragraphIndex = 2, text = "B"),
        TtsChunk(id = 2, paragraphIndex = 5, text = "C")
    )

    @Test
    fun `sentence index is scoped to the paragraph`() {
        assertEquals(0, TtsPlaybackCursorResolver.sentenceIndexInParagraph(chunks, 0))
        assertEquals(1, TtsPlaybackCursorResolver.sentenceIndexInParagraph(chunks, 1))
        assertEquals(0, TtsPlaybackCursorResolver.sentenceIndexInParagraph(chunks, 2))
    }

    @Test
    fun `restore resolves exact sentence and clamps within paragraph`() {
        assertEquals(1, TtsPlaybackCursorResolver.resolveChunkIndex(chunks, 2, 1))
        assertEquals(1, TtsPlaybackCursorResolver.resolveChunkIndex(chunks, 2, 99))
    }

    @Test
    fun `restore falls forward then falls back to final chunk`() {
        assertEquals(2, TtsPlaybackCursorResolver.resolveChunkIndex(chunks, 3, 0))
        assertEquals(2, TtsPlaybackCursorResolver.resolveChunkIndex(chunks, 8, 0))
    }

    @Test
    fun `listening starts at the sentence still visible on the page`() {
        val sentences = listOf(
            TtsChunk(id = 0, paragraphIndex = 0, text = "Một.", startFraction = 0f, endFraction = 0.4f),
            TtsChunk(id = 1, paragraphIndex = 0, text = "Hai.", startFraction = 0.4f, endFraction = 0.8f),
            TtsChunk(id = 2, paragraphIndex = 0, text = "Ba.", startFraction = 0.8f, endFraction = 1f),
            TtsChunk(id = 3, paragraphIndex = 1, text = "Bốn.")
        )

        assertEquals(0, TtsPlaybackCursorResolver.startIndexAt(sentences, 0, 0f))
        assertEquals(1, TtsPlaybackCursorResolver.startIndexAt(sentences, 0, 0.5f))
        assertEquals(2, TtsPlaybackCursorResolver.startIndexAt(sentences, 0, 0.7999f))
        assertEquals(3, TtsPlaybackCursorResolver.startIndexAt(sentences, 1, 0f))
        assertEquals(0, TtsPlaybackCursorResolver.startIndexAt(sentences, 9, 0f))
    }

    @Test
    fun `a place saved elsewhere is found by its sentence when paragraphs differ`() {
        val texts = listOf("Câu mở đầu của chương này.", "Câu thứ hai nói về trời mưa.", "Câu thứ ba nói về trời nắng.")
        val key = SentenceKey.of(texts, 2)
        val chapter = texts.mapIndexed { index, text -> TtsChunk(id = index, paragraphIndex = index * 3, text = text) }

        assertEquals(2, TtsPlaybackCursorResolver.startIndexAt(chapter, BookPoint(0, 0, sentenceKey = key)))
        assertEquals(1, TtsPlaybackCursorResolver.startIndexAt(chapter, BookPoint(0, 3, sentenceKey = "mat")))
        assertEquals(1, TtsPlaybackCursorResolver.startIndexAt(chapter, BookPoint(0, 3)))
    }

    @Test
    fun `empty chapter has no cursor`() {
        assertNull(TtsPlaybackCursorResolver.resolveChunkIndex(emptyList(), 0, 0))
    }
}
