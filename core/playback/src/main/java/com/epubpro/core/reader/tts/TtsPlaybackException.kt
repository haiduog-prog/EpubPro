package com.epubpro.core.reader.tts

import androidx.annotation.StringRes

/**
 * Lỗi nghiệp vụ của phiên phát TTS mang sẵn thông báo cho người dùng dưới dạng string resource.
 *
 * `TtsService` hiển thị [messageRes] thay vì `message` thô của exception, nhờ đó lỗi từ Room, IO
 * hay thư viện không lộ ra notification, bubble hoặc Reader.
 *
 * @property messageRes ID chuỗi trong `strings.xml` mô tả lỗi cho người dùng.
 * @property isRetryable `true` khi thử lại có thể được (mất mạng), nên phải giữ lại chỗ đang nghe.
 */
class TtsPlaybackException(
    @StringRes val messageRes: Int,
    val isRetryable: Boolean = false
) : IllegalStateException()
