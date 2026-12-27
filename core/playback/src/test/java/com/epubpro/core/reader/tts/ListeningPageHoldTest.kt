package com.epubpro.core.reader.tts

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm thử việc phân biệt trang do giọng đọc lật với trang người đọc tự lật. */
class ListeningPageHoldTest {
    private var now = 0L
    private val hold = ListeningPageHold<Int>({ now })

    @Test
    fun `pages are saved when nothing is being read aloud`() {
        assertFalse(hold.isHeld(1))
        assertFalse(hold.isHeld(1))
    }

    @Test
    fun `page left by the voice is not saved until the reader moves`() {
        hold.onSpeakingChanged(true)
        assertTrue(hold.isHeld(5))
        hold.onSpeakingChanged(false)
        // Trang của câu cuối báo về muộn.
        now = 1_000
        assertTrue(hold.isHeld(6))
        now = 60_000
        assertTrue(hold.isHeld(6))

        assertFalse(hold.isHeld(7))
        // Người đọc quay lại đúng trang đó thì là do họ chọn.
        assertFalse(hold.isHeld(6))
    }

    @Test
    fun `page opened at the listening place waits before being saved`() {
        now = 100
        hold.holdFor(ListeningPageHold.OPENING_MS)
        assertTrue(hold.isHeld(3))
        now = 100 + ListeningPageHold.OPENING_MS
        assertTrue(hold.isHeld(3))
        assertFalse(hold.isHeld(4))
    }

    /** Nghe lúc tắt màn hình, hết hẹn giờ rồi mới mở lại: trang của giọng đọc lúc đó mới báo về. */
    @Test
    fun `page drawn only after coming back is still the voice's page`() {
        hold.onSpeakingChanged(true)
        assertTrue(hold.isHeld(5))
        hold.onSpeakingChanged(false)
        now = 600_000
        hold.onScreenShown()
        now += 2_000
        assertTrue(hold.isHeld(8))
        now += 60_000
        assertTrue(hold.isHeld(8))
        assertFalse(hold.isHeld(9))

        hold.onScreenShown()
        assertFalse(hold.isHeld(10))
    }

    @Test
    fun `repeated idle reports do not extend the hold`() {
        hold.onSpeakingChanged(true)
        hold.onSpeakingChanged(false)
        now = 1_400
        hold.onSpeakingChanged(false)
        now = 1_600
        assertFalse(hold.isHeld(9))
    }
}
