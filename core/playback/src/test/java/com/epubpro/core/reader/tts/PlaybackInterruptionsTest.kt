package com.epubpro.core.reader.tts

import android.app.ApplicationExitInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm thử cách nhận ra lần nghe bị máy tắt giữa chừng. */
class PlaybackInterruptionsTest {
    private val playing = PlaybackInterruptions.PLAYING_MARK

    @Test
    fun onlyADeviceKillWhilePlayingCounts() {
        assertTrue(PlaybackInterruptions.isCutOff(ApplicationExitInfo.REASON_SIGNALED, playing.copyOf()))
        assertTrue(PlaybackInterruptions.isCutOff(ApplicationExitInfo.REASON_LOW_MEMORY, playing))

        assertFalse(PlaybackInterruptions.isCutOff(ApplicationExitInfo.REASON_SIGNALED, null))
        assertFalse(PlaybackInterruptions.isCutOff(ApplicationExitInfo.REASON_USER_REQUESTED, playing))
        assertFalse(PlaybackInterruptions.isCutOff(ApplicationExitInfo.REASON_CRASH, playing))
        assertFalse(PlaybackInterruptions.isCutOff(ApplicationExitInfo.REASON_EXIT_SELF, playing))
    }
}
