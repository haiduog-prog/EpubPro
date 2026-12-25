package com.epubpro.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Test

class TtsPlayerStateTest {

    private val chunk = TtsChunk(id = 3, paragraphIndex = 2, text = "Câu đang đọc")

    /**
     * Trạng thái đang đọc một câu ở thời điểm cho trước.
     *
     * @param progressMs Vị trí phát trong chương.
     * @param index Câu đang đọc.
     * @return Trạng thái đang phát.
     */
    private fun playing(progressMs: Long, index: Int = 3) = TtsPlayerState.Playing(
        bookId = "book",
        chapterIndex = 1,
        currentChunkIndex = index,
        totalChunks = 10,
        currentChunk = chunk,
        progressMs = progressMs,
        totalMs = 60_000L
    )

    @Test
    fun `clock ticks within a sentence give equal states`() {
        assertNotEquals(playing(1_000L), playing(2_000L))
        assertEquals(playing(1_000L).withoutClock(), playing(2_000L).withoutClock())
    }

    @Test
    fun `moving to another sentence still changes the state`() {
        assertNotEquals(playing(1_000L).withoutClock(), playing(1_000L, index = 4).withoutClock())
    }

    @Test
    fun `states without a clock are returned as they are`() {
        val paused = TtsPlayerState.Paused(currentChunkIndex = 3, totalChunks = 10, currentChunk = chunk)

        assertSame(paused, paused.withoutClock())
        assertSame(TtsPlayerState.Idle, TtsPlayerState.Idle.withoutClock())
    }
}
