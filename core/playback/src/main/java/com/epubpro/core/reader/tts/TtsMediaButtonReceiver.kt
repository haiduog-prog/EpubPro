package com.epubpro.core.reader.tts

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.session.MediaSession
import android.os.Build
import android.util.Log
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat

/**
 * Nghe tiếp cuốn gần nhất khi bấm nút phát trên tai nghe lúc [TtsService] không còn chạy.
 *
 * Khi còn MediaSession, hệ thống gửi nút thẳng vào phiên. Phiên đã đóng (hết hẹn giờ, đã dừng, máy tắt app) thì
 * hệ thống gửi cho receiver mà phiên cuối cùng đã đăng ký.
 */
class TtsMediaButtonReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MEDIA_BUTTON) return
        val event = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) ?: return
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && isPlayKey(event.keyCode)) {
            startListening(context)
        }
    }

    /**
     * Khởi động service theo cùng đường với widget: tự báo foreground, và tự dừng nếu chưa từng nghe cuốn nào.
     *
     * @param context Context nhận broadcast.
     */
    private fun startListening(context: Context) {
        val command = Intent(context, TtsService::class.java).setAction(TtsService.ACTION_WIDGET_PLAY_PAUSE)
        try {
            ContextCompat.startForegroundService(context, command)
        } catch (error: IllegalStateException) {
            // Android 12+ chặn khi máy không coi đây là thao tác của người dùng; không có gì để làm thay.
            Log.w("TtsMediaButtonReceiver", "Không khởi động được dịch vụ nghe", error)
        }
    }

    internal companion object {
        /**
         * Xét phím có nghĩa là "phát" khi chưa có gì đang phát hay không.
         *
         * @param keyCode Mã phím của [KeyEvent].
         * @return `true` với nút phát và nút giữa của tai nghe dây.
         */
        fun isPlayKey(keyCode: Int): Boolean = keyCode == KeyEvent.KEYCODE_MEDIA_PLAY ||
            keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
            keyCode == KeyEvent.KEYCODE_HEADSETHOOK

        /**
         * Đăng ký receiver này nhận nút phát sau khi phiên đóng.
         *
         * @param context Context của ứng dụng.
         * @param session Phiên phát.
         */
        fun register(context: Context, session: MediaSession) {
            val receiver = ComponentName(context, TtsMediaButtonReceiver::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                session.setMediaButtonBroadcastReceiver(receiver)
            } else {
                // Không đặt FLAG_IMMUTABLE: hệ thống phải điền được phím vừa bấm. Intent đã chỉ đích danh receiver.
                @Suppress("DEPRECATION")
                session.setMediaButtonReceiver(
                    PendingIntent.getBroadcast(
                        context, 0, Intent(Intent.ACTION_MEDIA_BUTTON).setComponent(receiver), 0
                    )
                )
            }
        }
    }
}
