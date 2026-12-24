package com.epubpro.feature.reader

import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/**
 * Không cho bàn phím mở trên trang sách. Các ô nhập của Reader nằm trong bảng dưới, là cửa sổ riêng, nên vẫn gõ
 * được bình thường.
 *
 * Vào Reader từ một màn đang mở bàn phím (tìm kiếm, thư viện) thì Android 11 giữ cờ "đang chờ hiện bàn phím"
 * cho tới khi cửa sổ mất tiêu điểm, nên gọi lệnh ẩn bao nhiêu lần bàn phím cũng tự bật lại và che chữ.
 *
 * Cờ được gỡ ngay ở `ON_PAUSE`, lúc bắt đầu rời Reader, để ô nhập của màn kế tiếp mở được bàn phím.
 *
 * @param window Cửa sổ đang hiển thị Reader.
 */
@Composable
internal fun KeepKeyboardOffPageEffect(window: Window?) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(window, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME ->
                    window?.addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
                Lifecycle.Event.ON_PAUSE ->
                    window?.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            window?.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        }
    }
}
