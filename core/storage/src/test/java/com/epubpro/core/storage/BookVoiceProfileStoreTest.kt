package com.epubpro.core.storage

import android.content.Context
import com.epubpro.core.storage.bookbible.InMemorySharedPreferences
import com.epubpro.domain.model.BookVoiceProfile
import com.epubpro.domain.model.NarratorVoice
import com.epubpro.domain.model.ReadingRhythm
import com.epubpro.domain.model.TtsSettings
import com.epubpro.domain.model.VieNeuQualityPreset
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock

/** Kiểm thử nơi lưu giọng đọc riêng của sách. */
class BookVoiceProfileStoreTest {
    private val files = mutableMapOf<String, InMemorySharedPreferences>()
    private val context: Context = mock {
        on { getSharedPreferences(any(), any()) } doAnswer { call ->
            files.getOrPut(call.getArgument(0)) { InMemorySharedPreferences() }
        }
    }
    private val defaults = TtsPreferencesManager(context)
    private val store = BookVoiceProfileStore(context, defaults)

    @Test
    fun `settings of one book never leak into another`() {
        defaults.saveSettings(TtsSettings(isConfigured = true, speed = 1.0f))
        store.saveSettings("a", TtsSettings(isConfigured = true, speed = 1.5f), isBookOnly = true)

        assertEquals(1.5f, store.settingsFor("a").speed)
        assertEquals(1.0f, store.settingsFor("b").speed)
        assertEquals(1.0f, defaults.getSettings().speed)
        assertEquals(1.5f, BookVoiceProfileStore(context, defaults).settingsFor("a").speed)
    }

    @Test
    fun `saving for all books drops the profile of the open book`() {
        store.saveSettings("a", TtsSettings(speed = 1.5f), isBookOnly = true)
        store.saveSettings("a", TtsSettings(isConfigured = true, speed = 0.9f), isBookOnly = false)

        assertFalse("a" in store.profiles.value)
        assertEquals(0.9f, store.settingsFor("a").speed)
        assertEquals(0.9f, store.settingsFor("b").speed)
    }

    @Test
    fun `first setup for one book counts as configured everywhere`() {
        store.saveSettings("a", TtsSettings(isConfigured = true, speed = 1.5f), isBookOnly = true)

        assertTrue(store.settingsFor("b").isConfigured)
        assertEquals(1.0f, store.settingsFor("b").speed)
    }

    @Test
    fun `downloading keeps the profile already chosen for the file`() {
        store.put("online:1", BookVoiceProfile(speed = 1.4f))
        store.copyIfMissing("online:1", "file-1")
        assertEquals(1.4f, store.settingsFor("file-1").speed)

        store.put("file-1", BookVoiceProfile(speed = 0.7f))
        store.copyIfMissing("online:1", "file-1")
        assertEquals(0.7f, store.settingsFor("file-1").speed)
    }

    @Test
    fun `json keeps every field and tells off from inherited`() {
        val full = BookVoiceProfile(
            narrator = NarratorVoice(isAiVoice = false, language = "en", voiceId = null),
            speed = 1.1f,
            pitch = 0.8f,
            vieNeuPreset = VieNeuQualityPreset.TURBO,
            dialogueVoiceId = "",
            femaleDialogueVoiceId = "vieneu:b",
            readsWithEmotion = false,
            rhythm = ReadingRhythm.CLEAR
        )
        listOf(full, BookVoiceProfile()).forEach { profile ->
            val text = BookVoiceProfileStore.encode(profile).toString()
            assertEquals(profile, BookVoiceProfileStore.decode(JSONObject(text)))
        }
    }
}
