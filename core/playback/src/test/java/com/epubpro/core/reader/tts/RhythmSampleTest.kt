package com.epubpro.core.reader.tts

import com.epubpro.domain.model.ReadingRhythm
import com.epubpro.domain.model.TtsSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm tra đoạn mẫu nghe thử nhịp đọc cho ra khác biệt giữa các mức. */
class RhythmSampleTest {

    private val text = "Trời đã về chiều.\n“Có ai không?” Lan hỏi.\n***\nSáng hôm sau, hai người lên đường."

    @Test
    fun `levels differ only in pace and the break line is not read`() {
        val byLevel = ReadingRhythm.entries.map { RhythmSample.chunks(text, TtsSettings(rhythm = it), 10) }
        assertEquals(1, byLevel.map { chunks -> chunks.map { it.text } }.distinct().size)
        assertTrue(byLevel[0].all { it.pauseBeforeMs == 0 && it.speedFactor == 1f })
        assertTrue(byLevel[1].last().pauseBeforeMs < byLevel[2].last().pauseBeforeMs)
        assertEquals((10 until 10 + byLevel[0].size).toList(), byLevel[0].map { it.id })
        assertTrue(byLevel[0].none { it.text.contains("*") })
    }
}
