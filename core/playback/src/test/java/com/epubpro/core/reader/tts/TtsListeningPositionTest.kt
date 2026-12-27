package com.epubpro.core.reader.tts

import com.epubpro.domain.model.TtsChunk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TtsListeningPositionTest {

    private val chunks = listOf(
        TtsChunk(id = 0, paragraphIndex = 0, text = "a".repeat(20)),
        TtsChunk(id = 1, paragraphIndex = 1, text = "b".repeat(30)),
        TtsChunk(id = 2, paragraphIndex = 1, text = "c".repeat(10)),
        TtsChunk(id = 3, paragraphIndex = 2, text = "d".repeat(40))
    )

    @Test
    fun `start of paragraph uses plain paragraph locator`() {
        val position = requireNotNull(TtsListeningPosition.of("book", 2, chunks, currentIndex = 1))

        assertEquals("epubpro:paragraph:1", position.point.toLocator())
        assertEquals(0.2f, position.chapterFraction, 0.0001f)
    }

    @Test
    fun `sentence in the middle of paragraph keeps fraction already read`() {
        val position = requireNotNull(TtsListeningPosition.of("book", 2, chunks, currentIndex = 2))

        assertEquals("epubpro:paragraph:1@0.7500", position.point.toLocator())
        assertEquals(0.5f, position.chapterFraction, 0.0001f)
    }

    @Test
    fun `book progress includes position in chapter but never completes the book`() {
        val middle = requireNotNull(TtsListeningPosition.of("book", 2, chunks, currentIndex = 2))
        val lastSentence = requireNotNull(TtsListeningPosition.of("book", 3, chunks, currentIndex = 3))

        assertEquals(0.625f, middle.bookProgress(totalChapters = 4), 0.0001f)
        assertTrue(lastSentence.bookProgress(totalChapters = 4) < 1f)
        assertEquals(0f, middle.bookProgress(totalChapters = 0), 0f)
    }

    @Test
    fun `missing book or sentence has no position`() {
        assertNull(TtsListeningPosition.of("", 0, chunks, currentIndex = 0))
        assertNull(TtsListeningPosition.of("book", 0, chunks, currentIndex = 9))
        assertNull(TtsListeningPosition.of("book", 0, emptyList(), currentIndex = 0))
    }
}
