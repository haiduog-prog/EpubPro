package com.epubpro.core.reader.tts

import com.epubpro.core.designsystem.R
import com.epubpro.core.tts.VieNeuPresetVoiceInfo
import com.epubpro.core.tts.VoiceRegion
import com.epubpro.core.tts.VoiceStyle
import org.junit.Assert.assertEquals
import org.junit.Test

/** Kiểm tra dòng mô tả ngắn dưới tên giọng VieNeu. */
class VoiceDescriptionTest {

    /** Giọng có vùng miền hiện đủ giới tính, vùng miền rồi tới phong cách. */
    @Test
    fun describesGenderRegionAndStyleInOrder() {
        val voice = voice(gender = "male", region = VoiceRegion.NORTH, style = VoiceStyle.STORYTELLING)

        assertEquals(
            listOf(
                R.string.tts_voice_gender_male,
                R.string.tts_voice_region_north,
                R.string.tts_voice_style_storytelling
            ).joinToString(" · "),
            voice.describe { it.toString() }
        )
    }

    /** Giọng riêng không rõ vùng miền thì bỏ phần đó và thêm nhãn giọng riêng ở cuối. */
    @Test
    fun skipsUnknownRegionAndMarksPersonalVoice() {
        val voice = voice(gender = "female", region = null, style = VoiceStyle.NATURAL, isPersonal = true)

        assertEquals(
            listOf(
                R.string.tts_voice_gender_female,
                R.string.tts_voice_style_natural,
                R.string.tts_voice_personal
            ).joinToString(" · "),
            voice.describe { it.toString() }
        )
    }

    /**
     * Tạo giọng mẫu, chỉ nêu các đặc điểm có mặt trong dòng mô tả.
     *
     * @param gender Giới tính giọng.
     * @param region Vùng miền, `null` nếu không rõ.
     * @param style Phong cách đọc.
     * @param isPersonal Giọng do người dùng tự lưu.
     * @return Thông tin giọng để gọi [describe].
     */
    private fun voice(
        gender: String,
        region: VoiceRegion?,
        style: VoiceStyle,
        isPersonal: Boolean = false
    ) = VieNeuPresetVoiceInfo(
        id = "voice",
        presetName = "voice",
        displayName = "Voice",
        language = "vi",
        gender = gender,
        region = region,
        style = style,
        isPersonal = isPersonal
    )
}
