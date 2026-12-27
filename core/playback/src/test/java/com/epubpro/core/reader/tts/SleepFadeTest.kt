package com.epubpro.core.reader.tts

import com.epubpro.domain.model.SleepTimerOption
import com.epubpro.domain.model.SleepTimerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepFadeTest {
    private fun minutes(seconds: Int) = sleepFadeGain(SleepTimerState(SleepTimerOption.MIN_15, seconds), 0L)
    private fun chapter(left: Int, ms: Long) =
        sleepFadeGain(SleepTimerState(SleepTimerOption.END_OF_CHAPTER, remainingChapters = left), ms)

    @Test
    fun `voice stays full until the last half minute then only goes down`() {
        assertEquals(1f, minutes(900), 0f)
        assertEquals(1f, minutes(30), 0f)
        val steps = (30 downTo 0).map(::minutes)
        assertEquals(steps.sortedDescending(), steps)
        assertTrue(steps.last() > 0f)
        assertEquals(steps.last(), sleepFadeGain(SleepTimerState(SleepTimerOption.MIN_15, isFinishingSentence = true), 0L), 0f)
    }

    @Test
    fun `chapter timer fades only at the end of the last chapter`() {
        assertEquals(1f, chapter(2, 1_000L), 0f)
        assertEquals(1f, chapter(1, 60_000L), 0f)
        assertTrue(chapter(1, 10_000L) < 0.6f)
    }

    @Test
    fun `no timer means full voice`() = assertEquals(1f, sleepFadeGain(SleepTimerState(), 0L), 0f)
}
