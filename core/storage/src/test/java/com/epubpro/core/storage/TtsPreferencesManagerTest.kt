package com.epubpro.core.storage

import android.content.Context
import com.epubpro.core.storage.bookbible.InMemorySharedPreferences
import com.epubpro.domain.model.ReadingRhythm
import com.epubpro.domain.model.TtsSettings
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock

/** Kiểm tra lưu và đọc lại lựa chọn giọng lời thoại, đọc có cảm xúc. */
class TtsPreferencesManagerTest {

    @Test
    fun `dialogue voices and emotion survive a reload`() {
        val prefs = InMemorySharedPreferences()
        val context: Context = mock { on { getSharedPreferences(any(), any()) } doReturn prefs }

        TtsPreferencesManager(context).saveSettings(
            TtsSettings(
                isAiVoice = true,
                voiceId = "vieneu:a",
                dialogueVoiceId = " vieneu:b ",
                femaleDialogueVoiceId = "",
                readsWithEmotion = true,
                rhythm = ReadingRhythm.LIGHT
            )
        )

        val loaded = TtsPreferencesManager(context).getSettings()
        assertEquals("vieneu:b", loaded.dialogueVoiceId)
        assertEquals(null, loaded.femaleDialogueVoiceId)
        assertEquals(true, loaded.readsWithEmotion)
        assertEquals(ReadingRhythm.LIGHT, loaded.rhythm)
    }
}
