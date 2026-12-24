package com.epubpro.core.reader.tts

import com.epubpro.domain.model.SleepTimerOption
import com.epubpro.domain.model.SleepTimerState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm thử hẹn giờ tắt giọng đọc. */
@OptIn(ExperimentalCoroutinesApi::class)
class TtsSleepTimerTest {
    private var speaking = true
    private var stops = 0

    /**
     * Tạo hẹn giờ chạy theo đồng hồ ảo của test.
     *
     * @receiver Scope của test.
     * @return Hẹn giờ, mỗi lần hết giờ thì tăng [stops] và tự bỏ hẹn như service.
     */
    private fun TestScope.timer(): TtsSleepTimer {
        lateinit var timer: TtsSleepTimer
        timer = TtsSleepTimer(backgroundScope, { currentTime }, { speaking }) {
            stops++
            timer.reset()
        }
        return timer
    }

    @Test
    fun countsDownEverySecond() = runTest {
        val timer = timer()
        timer.set(SleepTimerOption.MIN_15)
        assertEquals(SleepTimerState(SleepTimerOption.MIN_15, 900), timer.state.value)

        advanceTimeBy(1_000); runCurrent()
        assertEquals(899, timer.state.value.remainingSeconds)
        advanceTimeBy(60_400); runCurrent()
        assertEquals(839, timer.state.value.remainingSeconds)
        assertEquals(0, stops)
    }

    @Test
    fun waitsForTheSentenceThenStopsEvenIfItHangs() = runTest {
        val timer = timer()
        timer.set(SleepTimerOption.MIN_15)
        advanceTimeBy(900_000); runCurrent()

        assertTrue(timer.stopsAfterSentence)
        assertEquals(0, stops)

        advanceTimeBy(45_000); runCurrent()
        assertEquals(1, stops)
        assertEquals(SleepTimerState(), timer.state.value)
    }

    @Test
    fun stopsAtOnceWhenNothingIsBeingRead() = runTest {
        speaking = false
        timer().set(SleepTimerOption.MIN_30)
        advanceTimeBy(1_800_000); runCurrent()

        assertEquals(1, stops)
    }

    @Test
    fun choosingAgainReplacesTheOldTimer() = runTest {
        val timer = timer()
        timer.set(SleepTimerOption.MIN_15)
        advanceTimeBy(600_000)
        timer.set(SleepTimerOption.MIN_15)
        advanceTimeBy(600_000); runCurrent()

        assertEquals(300, timer.state.value.remainingSeconds)
        timer.set(SleepTimerOption.OFF)
        advanceTimeBy(3_600_000); runCurrent()
        assertEquals(0, stops)
    }

    @Test
    fun endOfChapterHasNoClock() = runTest {
        val timer = timer()
        timer.set(SleepTimerOption.END_OF_CHAPTER)
        advanceTimeBy(3_600_000); runCurrent()

        assertTrue(timer.stopsAtChapterEnd)
        assertFalse(timer.stopsAfterSentence)
        assertEquals(0, stops)
    }
}
