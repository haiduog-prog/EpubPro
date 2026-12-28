package com.epubpro.core.reader.tts

import com.epubpro.domain.model.CharacterVoice
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.model.TtsSettings
import com.epubpro.domain.model.withEnabledReplaceRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Kiểm tra câu dùng để nghe thử cách đọc; câu mẫu tự viết. */
class ReadingSampleTest {
    private val chunks = listOf(
        TtsChunk(0, 0, "Liora nhìn ra cửa."),
        TtsChunk(1, 1, "Trời đã tối.", 0f, 0.5f),
        TtsChunk(2, 1, "Anh gọi Liora hai lần.", 0.5f, 1f),
        TtsChunk(3, 2, "Không ai trả lời.")
    )
    private val none = ContentFilterPreferences()

    @Test
    fun `the sentence from the page on comes first then the chapter start`() {
        assertEquals("Anh gọi Liora hai lần.", ReadingSample.find(chunks, "liora", none, from = 1.0)?.shown)
        assertEquals("Liora nhìn ra cửa.", ReadingSample.find(chunks, "Liora", none, from = 2.0)?.shown)
        assertNull(ReadingSample.find(chunks, "Lio", none, from = 0.0))
        assertNull(ReadingSample.find(chunks, " ", none, from = 0.0))
    }

    @Test
    fun `the match points at the word on the page`() {
        val sample = ReadingSample.find(chunks, "Liora", none, from = 1.0)!!
        assertEquals("Liora", sample.shown.substring(sample.match))
    }

    @Test
    fun `an unsaved reading changes only the edited version`() {
        val sample = ReadingSample.find(chunks, "Liora", none, from = 1.0)!!
        val edited = none.withEnabledReplaceRule("Liora", "Li ô ra", isSpeechOnly = true, bookId = "sach")

        assertEquals("Anh gọi Liora hai lần.", sample.toSpeech(none, "sach", TtsSettings(), emptyList())?.text)
        assertEquals("Anh gọi Li ô ra hai lần.", sample.toSpeech(edited, "sach", TtsSettings(), emptyList())?.text)
        assertEquals(
            "Cách đọc riêng của sách khác không được dùng",
            "Anh gọi Liora hai lần.",
            sample.toSpeech(edited, "sach-khac", TtsSettings(), emptyList())?.text
        )
    }

    @Test
    fun `nothing is spoken when the whole sentence is skipped`() {
        val word = listOf(TtsChunk(0, 0, "Hừ."))
        val sample = ReadingSample.find(word, "Hừ", none, from = 0.0)!!
        val muted = none.withEnabledReplaceRule("Hừ", "", isSpeechOnly = true)
        assertNull(sample.toSpeech(muted, "sach", TtsSettings(), emptyList()))
    }

    @Test
    fun `the character voice is the same as when listening`() {
        val talk = listOf(
            TtsChunk(0, 0, "Liora quay lại nói:"),
            TtsChunk(1, 1, "\"Đi tìm Kael đi.\"")
        )
        val settings = TtsSettings(isAiVoice = true, voiceId = NARRATOR)
        val cast = listOf(CharacterVoice("Liora", emptyList(), CHARACTER))
        val sample = ReadingSample.find(talk, "Kael", none, from = 0.0)!!
        val edited = none.withEnabledReplaceRule("Kael", "Ka eo", isSpeechOnly = true)

        val parts = sample.toSpeech(edited, "sach", settings, cast)?.parts
        assertNotNull(parts)
        assertEquals(listOf(CHARACTER), parts!!.mapNotNull { it.voiceId }.distinct())
        assertEquals(true, parts.any { "Ka eo" in it.text })
    }

    private companion object {
        val voices = com.epubpro.core.tts.TtsVoiceCatalog.vieNeuTurboVoices.map { it.id }
        val NARRATOR = voices[0]
        val CHARACTER = voices[1]
    }
}
