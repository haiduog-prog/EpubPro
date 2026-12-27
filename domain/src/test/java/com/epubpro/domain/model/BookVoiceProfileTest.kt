package com.epubpro.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Kiểm thử giọng đọc riêng của sách. */
class BookVoiceProfileTest {
    private val defaults = TtsSettings(
        isConfigured = true,
        isAiVoice = true,
        voiceId = "vieneu:a",
        dialogueVoiceId = "vieneu:b",
        speed = 1.2f
    )

    @Test
    fun `choosing the same settings stores nothing`() {
        assertEquals(BookVoiceProfile(), BookVoiceProfile.from(defaults, defaults))
        assertEquals(defaults, BookVoiceProfile().resolve(defaults))
    }

    @Test
    fun `book with only its own speed still follows a new default voice`() {
        val profile = BookVoiceProfile.from(defaults.copy(speed = 0.8f), defaults)
        assertEquals(BookVoiceProfile(speed = 0.8f), profile)

        val resolved = profile.resolve(defaults.copy(voiceId = "vieneu:c", speed = 1.5f))
        assertEquals("vieneu:c", resolved.voiceId)
        assertEquals(0.8f, resolved.speed)
    }

    @Test
    fun `dialogue voice turned off for the book stays off`() {
        val profile = BookVoiceProfile.from(defaults.copy(dialogueVoiceId = null), defaults)
        assertEquals("", profile.dialogueVoiceId)
        assertNull(profile.resolve(defaults).dialogueVoiceId)
        assertNull(profile.resolve(defaults.copy(dialogueVoiceId = "vieneu:d")).dialogueVoiceId)
    }

    @Test
    fun `system voice replaces the AI voice as a whole`() {
        val chosen = defaults.copy(isAiVoice = false, language = "en", voiceId = null, pitch = 0.9f)
        val resolved = BookVoiceProfile.from(chosen, defaults).resolve(defaults)
        assertEquals(chosen.normalizedForPlayback(), resolved)
    }

    @Test
    fun `preset brings its own synthesis numbers`() {
        val profile = BookVoiceProfile.from(defaults.withVieNeuPreset(VieNeuQualityPreset.BALANCED), defaults)
        assertEquals(VieNeuQualityPreset.BALANCED.steps, profile.resolve(defaults).vieNeuSteps)
    }
}
