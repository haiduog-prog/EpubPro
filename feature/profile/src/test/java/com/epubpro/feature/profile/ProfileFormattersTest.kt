package com.epubpro.feature.profile

import com.epubpro.core.tts.TtsVoiceCatalog
import com.epubpro.domain.model.TtsSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Kiểm thử các hàm định dạng dòng phụ của tab Cá nhân. */
class ProfileFormattersTest {

    /** Tốc độ dùng dấu phẩy, 1 chữ số thập phân hoặc 2 khi cần. */
    @Test
    fun `speed uses Vietnamese decimal separator`() {
        assertEquals("1,0", formatTtsSpeed(1.0f))
        assertEquals("1,5", formatTtsSpeed(1.5f))
        assertEquals("1,25", formatTtsSpeed(1.25f))
        assertEquals("2,0", formatTtsSpeed(2.0f))
    }

    /** Cỡ chữ nguyên không có phần thập phân. */
    @Test
    fun `font size drops zero decimal`() {
        assertEquals("18", formatFontSize(18f))
        assertEquals("17,5", formatFontSize(17.5f))
    }

    /** Giọng AI lấy tên từ cả ba danh mục. */
    @Test
    fun `AI voice resolves display name from every catalog`() {
        val turbo = TtsVoiceCatalog.vieNeuTurboVoices.first()
        val nano = TtsVoiceCatalog.vieNeuVoices.first()
        val sherpa = TtsVoiceCatalog.aiVoices.first()

        listOf(
            turbo.id to turbo.displayName,
            nano.id to nano.displayName,
            sherpa.id to sherpa.displayName
        ).forEach { (id, name) ->
            assertEquals(
                ProfileVoiceLabel.Named(name),
                resolveVoiceLabel(TtsSettings(isAiVoice = true, voiceId = id))
            )
        }
    }

    /** Giọng hệ thống và giọng AI không hợp lệ có nhãn riêng. */
    @Test
    fun `system and unknown voices have their own labels`() {
        assertEquals(
            ProfileVoiceLabel.System,
            resolveVoiceLabel(TtsSettings(isAiVoice = false, voiceId = "vi-vn-x"))
        )
        assertEquals(
            ProfileVoiceLabel.NotSelected,
            resolveVoiceLabel(TtsSettings(isAiVoice = true, voiceId = null))
        )
        assertEquals(
            ProfileVoiceLabel.NotSelected,
            resolveVoiceLabel(TtsSettings(isAiVoice = true, voiceId = "khong-ton-tai"))
        )
    }

    /** Chỉ lấy host; địa chỉ không phân tích được trả về null. */
    @Test
    fun `server host is extracted or null`() {
        assertEquals("api.example.com", extractServerHost("https://api.example.com:8080/v1/"))
        assertEquals("192.168.1.10", extractServerHost(" http://192.168.1.10:3000 "))
        assertNull(extractServerHost(""))
        assertNull(extractServerHost("khong phai url"))
    }

    /** Mã phông lạ không có nhãn, tốc độ lẻ được làm tròn, host không hợp lệ trả về null. */
    @Test
    fun handlesUnusualValues() {
        assertEquals(com.epubpro.core.designsystem.R.string.reading_defaults_font_sans, fontFamilyLabelRes("sans-serif"))
        assertEquals(null, fontFamilyLabelRes("unknown-font"))
        assertEquals("2,0", formatTtsSpeed(1.999f))
        assertEquals(null, extractServerHost("https://my_server/api/"))
    }
}
