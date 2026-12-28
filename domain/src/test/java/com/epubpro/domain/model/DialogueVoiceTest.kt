package com.epubpro.domain.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** Kiểm tra giọng dùng để nghe thử lời của một nhân vật. */
class DialogueVoiceTest {

    private val settings = TtsSettings(isAiVoice = true, voiceId = "vieneu:narrator", speed = 1.4f, vieNeuSteps = 12)

    /** Giọng đầu tiên dùng được thắng, các thông số khác giữ nguyên. */
    @Test
    fun `first playable voice wins and tuning is kept`() {
        assertEquals(
            settings.copy(voiceId = "vieneu:hero"),
            settings.withDialogueVoice("vieneu:hero", "vieneu:dialogue")
        )
    }

    /** Chưa chọn hoặc giọng khác loại thì lùi về giọng lời thoại, rồi giọng người dẫn. */
    @Test
    fun `missing or foreign voice falls back like the book does`() {
        assertEquals("vieneu:dialogue", settings.withDialogueVoice(null, "vieneu:dialogue").voiceId)
        assertEquals("vieneu:dialogue", settings.withDialogueVoice("vieneu-turbo:hero", "vieneu:dialogue").voiceId)
        assertEquals("vieneu:narrator", settings.withDialogueVoice(null, null).voiceId)
    }
}
