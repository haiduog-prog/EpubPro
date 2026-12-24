package com.epubpro.core.reader.tts

import com.epubpro.domain.model.TtsChunk
import org.junit.Assert.assertEquals
import org.junit.Test

/** Kiểm thử số câu đọc lại khi nghe tiếp sau một lúc nghỉ. */
class TtsResumeRewindTest {
    private val minute = 60_000L
    private val chunks = List(20) { TtsChunk(id = it, paragraphIndex = it, text = "x".repeat(60)) }

    @Test
    fun longerBreaksGoFurtherBack() {
        assertEquals(15, TtsResumeRewind.startIndex(chunks, 15, 4 * minute))
        assertEquals(13, TtsResumeRewind.startIndex(chunks, 15, 6 * minute))
        assertEquals(11, TtsResumeRewind.startIndex(chunks, 15, 90 * minute))
        assertEquals(7, TtsResumeRewind.startIndex(chunks, 15, 48 * 60 * minute))
    }

    @Test
    fun staysInsideTheChapterAndIgnoresAClockSetBack() {
        assertEquals(0, TtsResumeRewind.startIndex(chunks, 2, 48 * 60 * minute))
        assertEquals(15, TtsResumeRewind.startIndex(chunks, 15, -minute))
        val longSentences = chunks.map { it.copy(text = "x".repeat(600)) }
        assertEquals(14, TtsResumeRewind.startIndex(longSentences, 15, 48 * 60 * minute))
    }
}
