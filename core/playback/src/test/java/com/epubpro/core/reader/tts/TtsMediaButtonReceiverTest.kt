package com.epubpro.core.reader.tts

import android.view.KeyEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm thử phím nào được phép bắt đầu nghe khi chưa có gì đang phát. */
class TtsMediaButtonReceiverTest {

    @Test
    fun onlyPlayKeysStartListening() {
        listOf(KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK)
            .forEach { assertTrue(TtsMediaButtonReceiver.isPlayKey(it)) }
        listOf(KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_MEDIA_NEXT)
            .forEach { assertFalse(TtsMediaButtonReceiver.isPlayKey(it)) }
    }
}
