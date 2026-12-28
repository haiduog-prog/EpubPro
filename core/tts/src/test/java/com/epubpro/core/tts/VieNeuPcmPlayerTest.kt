package com.epubpro.core.tts

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Kiểm tra lúc nào [VieNeuPcmPlayer] mở track, vì mở track là lấy audio focus của sách đang nghe. */
class VieNeuPcmPlayerTest {

    /** Đếm số lần mở và đóng track thay vì dùng `AudioTrack` thật. */
    private class CountingPlayer : VieNeuPcmPlayer() {
        var openCount = 0
        var flushCount = 0

        var onOpening: () -> Unit = {}
        var writeFailure: Throwable? = null

        /** Track đang mở, tức còn giữ audio focus. */
        var isOpen = false

        override fun ensureStarted(): Long {
            onOpening()
            openCount++
            isOpen = true
            return 1L
        }

        override fun writeSamples(samples: FloatArray, expectedEpoch: Long, isCancelled: () -> Boolean): Long {
            writeFailure?.let { throw it }
            return -1L
        }

        override fun pauseAndFlush() {
            flushCount++
            isOpen = false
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

    @Test
    fun `playOneShot closes the track when writing fails`() = runTest {
        val player = CountingPlayer().apply { writeFailure = IllegalStateException("boom") }

        val result = runCatching { player.playOneShot(FloatArray(10)) }

        // Coroutine có thể bọc lại lỗi khi chuyển luồng nên chỉ so nội dung.
        assertEquals("boom", result.exceptionOrNull()?.message)
        assertEquals(1, player.openCount)
        assertFalse(player.isOpen)
    }

    @Test
    fun `playOneShot stopped while the track is opening still closes it`() = runTest {
        val player = CountingPlayer()
        var cancelled = false
        player.onOpening = {
            cancelled = true
            player.pauseAndFlush()
        }

        player.playOneShot(FloatArray(10)) { cancelled }

        assertEquals(1, player.openCount)
        assertFalse(player.isOpen)
    }
}
