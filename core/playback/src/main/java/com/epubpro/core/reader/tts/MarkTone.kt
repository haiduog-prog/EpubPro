package com.epubpro.core.reader.tts

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.util.Log

/** Tiếng báo ngắn khi đánh dấu bằng tai nghe; phát chồng lên giọng đọc, không làm giọng đọc dừng. */
internal class MarkTone {
    private val handler = Handler(Looper.getMainLooper())

    /**
     * Phát tiếng báo. Máy không mở được bộ phát tiếng thì bỏ qua, dấu trang vẫn được lưu.
     *
     * @param isSaved `true` để báo đã lưu, `false` để báo chưa lưu được.
     */
    fun play(isSaved: Boolean) {
        try {
            val generator = ToneGenerator(AudioManager.STREAM_MUSIC, VOLUME)
            handler.postDelayed(generator::release, RELEASE_DELAY_MS)
            generator.startTone(
                if (isSaved) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_NACK,
                DURATION_MS
            )
        } catch (error: RuntimeException) {
            Log.w("MarkTone", "Không phát được tiếng báo", error)
        }
    }

    private companion object {
        /** Thấp hơn giọng đọc một chút để không giật mình khi đeo tai nghe. */
        const val VOLUME = 60
        const val DURATION_MS = 300
        const val RELEASE_DELAY_MS = 1_000L
    }
}
