package com.epubpro.core.reader.tts

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Giành phím tai nghe cho app khi đọc bằng giọng hệ thống.
 *
 * Android gửi phím tai nghe tới app vừa phát tiếng gần nhất. Tiếng của giọng hệ thống do app giọng đọc của máy phát ra,
 * nên hệ thống không coi EpubPro là app đang phát và phím bị bỏ qua hoặc tới app nghe nhạc mở trước đó. Phát một đoạn
 * im lặng rất ngắn từ chính app là đủ để được tính.
 */
internal class MediaButtonClaim {
    private val handler = Handler(Looper.getMainLooper())

    /** Phát đoạn im lặng. Không phát được thì bỏ qua, việc đọc vẫn chạy bình thường. */
    fun claim() {
        val silence = ShortArray(SAMPLE_RATE * DURATION_MS / 1_000)
        try {
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(silence.size * Short.SIZE_BYTES)
                .build()
            handler.postDelayed(track::release, RELEASE_DELAY_MS)
            track.write(silence, 0, silence.size)
            track.play()
        } catch (error: UnsupportedOperationException) {
            Log.w(TAG, "Không mở được đoạn im lặng", error)
        } catch (error: IllegalStateException) {
            Log.w(TAG, "Không phát được đoạn im lặng", error)
        }
    }

    private companion object {
        const val TAG = "MediaButtonClaim"
        const val SAMPLE_RATE = 16_000
        const val DURATION_MS = 200
        const val RELEASE_DELAY_MS = 1_000L
    }
}
