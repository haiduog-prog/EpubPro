package com.epubpro.core.tts

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Kiểm tra lúc nào [VieNeuPcmPlayer] mở track, vì mở track là lấy audio focus của sách đang nghe. */
class VieNeuPcmPlayerTest {

    /** Đếm số lần mở và đóng track thay vì dùng `AudioTrack` thật. */
    private class CountingPlayer : VieNeuPcmPlayer() {
        var openCount = 0
        var flushCount = 0

        override fun ensureStarted(): Long {
            openCount++
            return 1L
        }

        override fun writeSamples(samples: FloatArray, expectedEpoch: Long, isCancelled: () -> Boolean): Long = -1L

        override fun pauseAndFlush() {
            flushCount++
        }
    }

    @Test
    fun `playOneShot cancelled before opening never takes the track`() = runTest {
        val player = CountingPlayer()

        player.playOneShot(FloatArray(10)) { true }

        assertEquals(0, player.openCount)
    }

    @Test
    fun `playOneShot closes the track when writing stops early`() = runTest {
        val player = CountingPlayer()

        player.playOneShot(FloatArray(10)) { false }

        assertEquals(1, player.openCount)
        assertEquals(2, player.flushCount)
    }
}
