package com.epubpro.core.reader.tts

import androidx.annotation.StringRes
import com.epubpro.core.designsystem.R
import com.epubpro.core.tts.VieNeuPresetVoiceInfo
import com.epubpro.core.tts.VoiceRegion
import com.epubpro.core.tts.VoiceStyle

/**
 * Dòng mô tả ngắn dưới tên giọng, ví dụ "Nữ · Bắc · Phong cách kể chuyện".
 *
 * @param getString Hàm đọc chuỗi theo resource ID; truyền vào để dùng được cả ở ViewModel lẫn engine TTS.
 * @return Các đặc điểm của giọng, cách nhau bằng dấu chấm giữa.
 */
fun VieNeuPresetVoiceInfo.describe(getString: (Int) -> String): String = listOfNotNull(
    if (gender == "male") R.string.tts_voice_gender_male else R.string.tts_voice_gender_female,
    region?.labelRes(),
    style.labelRes(),
    R.string.tts_voice_personal.takeIf { isPersonal },
).joinToString(" · ") { getString(it) }

/**
 * Tên vùng miền của giọng.
 *
 * @return ID chuỗi tên vùng miền.
 */
@StringRes
private fun VoiceRegion.labelRes(): Int = when (this) {
    VoiceRegion.NORTH -> R.string.tts_voice_region_north
    VoiceRegion.CENTRAL -> R.string.tts_voice_region_central
    VoiceRegion.SOUTH -> R.string.tts_voice_region_south
}

/**
 * Tên phong cách đọc của giọng.
 *
 * @return ID chuỗi tên phong cách.
 */
@StringRes
private fun VoiceStyle.labelRes(): Int = when (this) {
    VoiceStyle.NATURAL -> R.string.tts_voice_style_natural
    VoiceStyle.STORYTELLING -> R.string.tts_voice_style_storytelling
    VoiceStyle.NOVEL -> R.string.tts_voice_style_novel
    VoiceStyle.NEWS -> R.string.tts_voice_style_news
}
