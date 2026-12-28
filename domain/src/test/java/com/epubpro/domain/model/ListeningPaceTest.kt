package com.epubpro.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm thử ước tính thời gian nghe một chương. */
class ListeningPaceTest {
    private val chapter = List(10) { "a".repeat(1_500) }.joinToString("\n\n")

    @Test
    fun estimateIsBelowPlainReadingTimeAndFollowsSpeed() {
        val normal = ListeningPace().durationMs(chapter)
        assertEquals("15.000 chữ ở mức 20 chữ một giây", 750_000.0, normal.toDouble(), 10.0)
        assertEquals(normal / 2.0, ListeningPace(2f).durationMs(chapter).toDouble(), 10.0)
    }

    @Test
    fun dialogueAndRhythmAddPauses() {
        val dialogue = List(10) { "“${"a".repeat(1_498)}”" }.joinToString("\n\n")
        val plain = ListeningPace().durationMs(chapter)
        val clear = ListeningPace(rhythm = ReadingRhythm.CLEAR)
        assertEquals("Tắt nhịp thì lời thoại không nghỉ thêm", plain, ListeningPace().durationMs(dialogue))
        assertTrue(clear.durationMs(chapter) > plain)
        assertTrue(clear.durationMs(dialogue) > clear.durationMs(chapter))
    }

    @Test
    fun measuredVoiceReplacesTheGuess() {
        val slow = ListeningPace(rhythm = ReadingRhythm.CLEAR, measuredCharactersPerSecond = 10)
        assertEquals("Số đo đã gồm khoảng nghỉ nên không cộng thêm", 1_425_000.0, slow.durationMs(chapter).toDouble(), 10.0)
        assertEquals(712_500.0, slow.copy(speed = 2f).durationMs(chapter).toDouble(), 10.0)
    }

    @Test
    fun countsOnlyWhatIsLeft() {
        assertEquals(ListeningPace().durationMs(chapter) * 0.3, ListeningPace().durationMs(chapter, 7).toDouble(), 10.0)
        assertEquals(0L, ListeningPace().durationMs(chapter, 99))
        assertEquals(0L, ListeningPace().durationMs(""))
    }
}
