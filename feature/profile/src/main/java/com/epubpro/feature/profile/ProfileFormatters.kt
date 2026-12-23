package com.epubpro.feature.profile

import androidx.annotation.StringRes
import com.epubpro.core.designsystem.R
import com.epubpro.core.tts.TtsVoiceCatalog
import com.epubpro.domain.model.TtsSettings
import java.net.URI
import java.util.Locale

/** Giọng đọc đang chọn, ở dạng chưa phụ thuộc string resource. */
internal sealed interface ProfileVoiceLabel {
    /**
     * Giọng AI có trong danh mục.
     *
     * @property name Tên hiển thị của giọng.
     */
    data class Named(val name: String) : ProfileVoiceLabel

    /** Đang dùng giọng đọc của hệ thống. */
    data object System : ProfileVoiceLabel

    /** Chọn giọng AI nhưng chưa có giọng hợp lệ. */
    data object NotSelected : ProfileVoiceLabel
}

/**
 * Xác định giọng đọc cần hiển thị ở tab Cá nhân.
 *
 * @param settings Cài đặt đọc thành tiếng hiện tại.
 * @return Tên giọng AI, giọng hệ thống, hoặc trạng thái chưa chọn giọng.
 */
internal fun resolveVoiceLabel(settings: TtsSettings): ProfileVoiceLabel {
    if (!settings.isAiVoice) return ProfileVoiceLabel.System
    val id = settings.voiceId
    val name = TtsVoiceCatalog.findVieNeuTurbo(id)?.displayName
        ?: TtsVoiceCatalog.findVieNeu(id)?.displayName
        ?: TtsVoiceCatalog.find(id)?.displayName
    return name?.let { ProfileVoiceLabel.Named(it) } ?: ProfileVoiceLabel.NotSelected
}

/**
 * Định dạng tốc độ đọc theo kiểu Việt Nam, ví dụ `1,0` hoặc `1,25`.
 *
 * @param speed Tốc độ đọc.
 * @return Chuỗi có dấu phẩy thập phân, 1 chữ số, hoặc 2 chữ số khi cần.
 */
internal fun formatTtsSpeed(speed: Float): String =
    String.format(Locale.US, "%.2f", speed).removeSuffix("0").replace('.', ',')

/**
 * Định dạng cỡ chữ, bỏ phần thập phân khi là số nguyên.
 *
 * @param fontSizeSp Cỡ chữ tính bằng sp.
 * @return Chuỗi như `18` hoặc `17,5`.
 */
internal fun formatFontSize(fontSizeSp: Float): String =
    String.format(Locale.US, "%.1f", fontSizeSp).removeSuffix(".0").replace('.', ',')

/**
 * Lấy nhãn phông chữ tương ứng với mã phông lưu trong cài đặt đọc.
 *
 * @param fontFamily Mã phông chữ (`serif`, `sans-serif`, `monospace`).
 * @return String resource của nhãn, hoặc `null` nếu không nhận ra mã.
 */
@StringRes
internal fun fontFamilyLabelRes(fontFamily: String): Int? = when (fontFamily) {
    "serif" -> R.string.reading_defaults_font_serif
    "sans-serif" -> R.string.reading_defaults_font_sans
    "monospace" -> R.string.reading_defaults_font_mono
    else -> null
}

/**
 * Lấy tên máy chủ từ địa chỉ API để hiển thị gọn.
 *
 * @param baseUrl Địa chỉ API đầy đủ.
 * @return Tên máy chủ, hoặc `null` nếu địa chỉ không phân tích được.
 */
internal fun extractServerHost(baseUrl: String): String? =
    runCatching { URI(baseUrl.trim()).host }.getOrNull()?.takeIf { it.isNotBlank() }
