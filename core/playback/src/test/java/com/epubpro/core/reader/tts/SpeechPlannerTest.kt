package com.epubpro.core.reader.tts

import com.epubpro.domain.model.TtsSettings
import com.epubpro.domain.model.TtsSpeechPart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm tra quy tắc nhận lời thoại, nam nữ và cảm xúc của [SpeechPlanner]. */
class SpeechPlannerTest {

    private val voices = TtsSettings(
        isAiVoice = true,
        voiceId = "vieneu:narrator",
        dialogueVoiceId = "vieneu:common",
        femaleDialogueVoiceId = "vieneu:female"
    )
    private val emotion = voices.copy(readsWithEmotion = true)

    private fun plan(
        vararg sentences: String,
        index: Int = 0,
        previous: String? = null,
        settings: TtsSettings = voices
    ): List<TtsSpeechPart> = SpeechPlanner.plan(sentences.toList(), index, listOfNotNull(previous), settings)

    private fun narrator(text: String) = TtsSpeechPart(text)
    private fun talk(text: String, voice: String = "vieneu:common") = TtsSpeechPart(text, voice)

    /** Thẻ cảm xúc đặt ở phần lời thoại, hoặc `null` khi không có. */
    private fun tagOf(sentence: String, previous: String? = null): String? =
        plan(sentence, previous = previous, settings = emotion)
            .firstNotNullOfOrNull { Regex("""^\[[^\]]+]""").find(it.text)?.value }

    @Test
    fun `curly and straight quotes are dialogue`() {
        assertEquals(listOf(talk("“Đi thôi.”")), plan("“Đi thôi.”"))
        assertEquals(listOf(talk("\"Đi thôi.\"")), plan("\"Đi thôi.\""))
    }

    @Test
    fun `quote opened in one sentence and closed in the next covers both`() {
        assertEquals(listOf(talk("“Đi thôi.")), plan("“Đi thôi.", "Ta chờ.”", index = 0))
        assertEquals(listOf(talk("Ta chờ.”")), plan("“Đi thôi.", "Ta chờ.”", index = 1))
    }

    @Test
    fun `narration before and after the quote keeps the narrator voice`() {
        assertEquals(
            listOf(narrator("Ông ta nói:"), talk("“Đi thôi.”")),
            plan("Ông ta nói: “Đi thôi.”")
        )
        assertEquals(
            listOf(talk("“Đi thôi,”"), narrator("ông ta nói.")),
            plan("“Đi thôi,” ông ta nói.")
        )
        assertEquals(
            listOf(talk("“Đi thôi.”"), narrator("hắn nói.")),
            plan("“Đi thôi.”, hắn nói.")
        )
    }

    @Test
    fun `quoted term and unclosed quote are narration`() {
        assertTrue(plan("Cái gọi là \"thiên tài\" kia đã tới.").isEmpty())
        assertTrue(plan("Hắn nhìn chữ \"thiên rồi đi.").isEmpty())
        assertEquals(listOf(narrator("Hắn nói:"), talk("“Đi thôi.")), plan("Hắn nói: “Đi thôi."))
    }

    @Test
    fun `dash dialogue alternates with narration`() {
        val first = plan("- Đi thôi!", "- Hắn nói.", "- Ta chờ.", index = 0)
        assertEquals(listOf(talk("- Đi thôi!")), first)
        assertTrue(plan("- Đi thôi!", "- Hắn nói.", "- Ta chờ.", index = 1).isEmpty())
        assertEquals(listOf(talk("- Ta chờ.")), plan("- Đi thôi!", "- Hắn nói.", "- Ta chờ.", index = 2))
        assertEquals(
            listOf(talk("- Đi thôi!"), narrator("Hắn nói.")),
            plan("- Đi thôi! - Hắn nói.")
        )
    }

    @Test
    fun `stat line starting with a dash is not dialogue`() {
        assertTrue(plan("- Lực lượng: 15").isEmpty())
    }

    @Test
    fun `a woman who is only spoken to does not change the voice`() {
        listOf(
            "Lâm Phong nói với nàng: “Đi thôi.”",
            "Lâm Phong hỏi cô: “Đi thôi.”",
            "Lâm Phong nhìn nàng cười nói: “Đi thôi.”"
        ).forEach { assertEquals(it, "vieneu:common", plan(it).last().voiceId) }
        assertEquals("vieneu:female", plan("“Đi thôi,” nàng nói với Lâm Phong.").first().voiceId)
        assertEquals("vieneu:female", plan("Một thiếu nữ hỏi: “Đi thôi.”").last().voiceId)
    }

    @Test
    fun `gender follows the subject of the speaking clause`() {
        assertEquals("vieneu:female", plan("Nàng nói: “Đi thôi.”").last().voiceId)
        assertEquals("vieneu:common", plan("Hắn nói: “Đi thôi.”").last().voiceId)
        assertEquals("vieneu:common", plan("Tiểu Vũ nói: “Đi thôi.”").last().voiceId)
        assertEquals("vieneu:common", plan("Hắn nhìn nàng nói: “Đi thôi.”").last().voiceId)
        assertEquals("vieneu:common", plan("Nghe nàng nói, hắn đáp: “Đi thôi.”").last().voiceId)
        assertEquals("vieneu:common", plan("Nàng cười, hắn hỏi: “Đi thôi.”").last().voiceId)
        assertEquals("vieneu:common", plan("Nàng là đạo lữ của hắn, hắn nói: “Đi thôi.”").last().voiceId)
        assertEquals("vieneu:common", plan("Hắn cười, nói: “Đi thôi.”").last().voiceId)
        assertEquals("vieneu:female", plan("Hắn im lặng, nàng hỏi: “Đi thôi.”").last().voiceId)
        assertEquals("vieneu:female", plan("Nàng bước tới, khẽ cười nói: “Đi thôi.”").last().voiceId)
    }

    @Test
    fun `lead sentence of the previous paragraph ending with a colon tells the speaker`() {
        assertEquals("vieneu:female", plan("“Đi thôi.”", previous = "Cô gái khẽ nói:").single().voiceId)
        assertEquals("vieneu:common", plan("“Đi thôi.”", previous = "Cô gái khẽ nói.").single().voiceId)
    }

    @Test
    fun `female only setting leaves unknown speakers to the narrator`() {
        val femaleOnly = voices.copy(dialogueVoiceId = null)
        assertTrue(plan("Hắn nói: “Đi thôi.”", settings = femaleOnly).isEmpty())
        assertEquals("vieneu:female", plan("Nàng nói: “Đi thôi.”", settings = femaleOnly).last().voiceId)
    }

    @Test
    fun `each emotion cue adds its tag`() {
        assertEquals("[cười]", tagOf("Hắn cười nói: “Đi thôi.”"))
        assertEquals("[thở dài]", tagOf("Hắn thở dài: “Đi thôi.”"))
        assertEquals("[thở dài]", tagOf("Hắn than thở: “Đi thôi.”"))
        assertEquals("[hắng giọng]", tagOf("Hắn hắng giọng: “Đi thôi.”"))
        assertEquals("[hắng giọng]", tagOf("Hắn ho khan: “Đi thôi.”"))
        assertEquals("[hắng giọng]", tagOf("Hắn ho nhẹ: “Đi thôi.”"))
        assertEquals("[cười]", tagOf("“Đi thôi.”", previous = "Hắn cười:"))
    }

    @Test
    fun `negated cues add no tag`() {
        assertEquals(null, tagOf("Hắn mỉm cười: “Đi thôi.”"))
        assertEquals(null, tagOf("Nở nụ cười, hắn nói: “Đi thôi.”"))
        assertEquals(null, tagOf("Hắn không cười: “Đi thôi.”"))
    }

    @Test
    fun `laughter that is not cheerful adds no tag`() {
        listOf(
            "Lâm Phong cười lạnh: “Muốn chết!”",
            "Hắn cười khổ nói: “Thôi vậy.”",
            "Hắn cười gằn: “Chết đi!”",
            "Hắn cười nhạt: “Vậy sao?”",
            "Hắn không hề cười, nói: “Đi.”",
            "Hắn cười không nổi, nói: “Đi.”",
            "Hắn thu lại tiếng cười, nghiêm giọng nói: “Đi!”",
            "Trên mặt hắn hiện lên vẻ tươi cười: “Tốt.”",
            "Hắn nói: “Đừng có cười!”"
        ).forEach { assertEquals(it, null, tagOf(it)) }
    }

    @Test
    fun `real laughter sighs and coughs keep their tag`() {
        assertEquals("[cười]", tagOf("Nàng khẽ cười: “Đi thôi.”"))
        assertEquals("[cười]", tagOf("Hắn cười ha hả: “Tốt!”"))
        assertEquals("[cười]", tagOf("Hắn phá lên cười: “Tốt!”"))
        assertEquals("[cười]", tagOf("Hắn không nhịn được cười nói: “Tốt!”"))
        assertEquals("[cười]", tagOf("Nghe vậy, hắn cười nói: “Tốt!”"))
        assertEquals("[cười]", tagOf("“Tốt!” Hắn cười nói."))
        assertEquals("[thở dài]", tagOf("Hắn không khỏi thở dài: “Thôi.”"))
        assertEquals("[thở dài]", tagOf("Hắn thở dài, lắc đầu nói: “Thôi.”"))
        assertEquals("[thở dài]", tagOf("Hắn khẽ thở ra một hơi: “Thôi.”"))
        assertEquals("[hắng giọng]", tagOf("Hắn ho khụ khụ: “Đi.”"))
    }

    @Test
    fun `someone else laughing does not reach the speaker`() {
        listOf(
            "Mọi người cười rộ lên, hắn tức giận quát: “Im miệng!”",
            "Nàng cười, Lâm Phong lắc đầu: “Im miệng!”",
            "“Ngươi đi đi.” Hắn nói xong, cô gái bên cạnh bật cười.",
            "“Ngươi đi đi.” Nghe vậy, nàng cười.",
            "Nàng cười. “Đi đâu?” Hắn hỏi."
        ).forEach { assertEquals(it, null, tagOf(it)) }
    }

    @Test
    fun `each dialogue gets the emotion of its own speaker`() {
        assertEquals(
            listOf("“Đi đâu?”", "[cười] “Về nhà.”"),
            plan("“Đi đâu?” Hắn hỏi. “Về nhà.” Nàng cười đáp.", settings = emotion)
                .filter { it.voiceId != null }
                .map { it.text }
        )
        assertEquals(
            listOf("“Đi.”", "[cười] “Chờ.”"),
            plan("“Đi.” Hắn cười nói: “Chờ.”", settings = emotion).filter { it.voiceId != null }.map { it.text }
        )
    }

    @Test
    fun `lead from the previous paragraph marks only the first dialogue`() {
        assertEquals(
            listOf(talk("[cười] “Đi.” “Chờ.”")),
            plan("“Đi.” “Chờ.”", previous = "Hắn cười:", settings = emotion)
        )
    }

    @Test
    fun `written laughter sighs and coughs become the real sound`() {
        assertEquals(listOf(talk("[cười] tốt lắm!”")), plan("“Ha ha, tốt lắm!”", settings = emotion))
        assertEquals(listOf(talk("[thở dài] thôi vậy.”")), plan("“Haizz, thôi vậy.”", settings = emotion))
        assertEquals(listOf(talk("[hắng giọng] ta không sao.”")), plan("“Khụ khụ, ta không sao.”", settings = emotion))
        assertEquals(
            listOf(talk("[cười] tốt!"), narrator("Hắn cười nói.")),
            plan("- Ha ha, tốt! - Hắn cười nói.", settings = emotion)
        )
        assertEquals(listOf(talk("[cười]")), plan("“Ha ha ha!", "Ngươi thua rồi!”", settings = emotion))
        assertEquals(listOf(talk("Ngươi thua rồi!”")), plan("“Ha ha ha!", "Ngươi thua rồi!”", index = 1, settings = emotion))
    }

    @Test
    fun `written sounds stay as words for names and when emotion is off`() {
        assertEquals(listOf(talk("“Hà Hà, ngươi đâu?”")), plan("“Hà Hà, ngươi đâu?”", settings = emotion))
        assertEquals(listOf(talk("“Ha ha, tốt lắm!”")), plan("“Ha ha, tốt lắm!”"))
    }

    @Test
    fun `only the first dialogue of a paragraph gets the tag`() {
        val sentences = arrayOf("“Đi.” Hắn cười.", "“Chờ.”")
        val tagged = plan(*sentences, index = 0, settings = emotion)
        assertEquals("[cười] “Đi.”", tagged.first().text)
        assertTrue(plan(*sentences, index = 1, settings = emotion).none { "[cười]" in it.text })
    }

    @Test
    fun `emotion without dialogue voice keeps the narrator voice`() {
        val onlyEmotion = emotion.copy(dialogueVoiceId = null, femaleDialogueVoiceId = null)
        assertEquals(
            listOf(narrator("Hắn cười:"), narrator("[cười] “Đi thôi.”")),
            plan("Hắn cười: “Đi thôi.”", settings = onlyEmotion)
        )
    }

    @Test
    fun `nothing is planned when both features are off or the voice is not VieNeu`() {
        val off = voices.copy(dialogueVoiceId = null, femaleDialogueVoiceId = null)
        assertTrue(plan("Hắn cười: “Đi thôi.”", settings = off).isEmpty())
        assertTrue(plan("Hắn cười: “Đi thôi.”", settings = emotion.copy(isAiVoice = false)).isEmpty())
    }

    @Test
    fun `joined parts lose no words`() {
        val sentence = "Hắn nói: “Đi thôi,” rồi quay sang “Chờ ta.” và bước đi"
        val parts = plan(sentence)
        val words = { text: String -> Regex("""\p{L}+""").findAll(text).map { it.value }.toList() }
        assertEquals(words(sentence), words(parts.joinToString(" ") { it.text }))
    }
}
