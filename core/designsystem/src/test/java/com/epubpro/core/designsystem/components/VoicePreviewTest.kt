package com.epubpro.core.designsystem.components

import org.junit.Assert.assertEquals
import org.junit.Test

/** Kiểm tra nút nghe thử nào sáng lên khi đang nghe một giọng. */
class VoicePreviewTest {

    /** Không nghe gì thì mọi nút đều chờ, kể cả dòng mặc định có mã giọng `null`. */
    @Test
    fun `nothing playing leaves every button idle`() {
        val preview: VoicePreview? = null
        assertEquals(VoicePreviewStatus.IDLE, preview.statusOf("Lâm Phong"))
        assertEquals(VoicePreviewStatus.IDLE, preview.statusOf("Lâm Phong", null))
    }

    /** Chỉ đúng dòng giọng đang nghe của đúng người đổi trạng thái; nút chung của người đó luôn dừng được. */
    @Test
    fun `only the voice being heard is busy`() {
        val preview = VoicePreview("Lâm Phong", "vieneu:a")
        assertEquals(VoicePreviewStatus.LOADING, preview.statusOf("Lâm Phong"))
        assertEquals(VoicePreviewStatus.LOADING, preview.statusOf("Lâm Phong", "vieneu:a"))
        assertEquals(VoicePreviewStatus.IDLE, preview.statusOf("Lâm Phong", "vieneu:b"))
        assertEquals(VoicePreviewStatus.IDLE, preview.statusOf("Lâm Phong", null))
        assertEquals(VoicePreviewStatus.IDLE, preview.statusOf("Tô Nhi", "vieneu:a"))
        assertEquals(VoicePreviewStatus.PLAYING, preview.copy(isLoading = false).statusOf("Lâm Phong", "vieneu:a"))
    }
}
