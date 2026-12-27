package com.epubpro.core.reader.tts

import com.epubpro.domain.model.CharacterVoice
import com.epubpro.domain.model.TtsSettings
import com.epubpro.domain.model.TtsSpeechPart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm tra giọng riêng cho từng nhân vật của [SpeechPlanner]. Mọi câu mẫu là câu tự viết. */
class SpeechPlannerCastTest {

    private val settings = TtsSettings(isAiVoice = true, voiceId = "vieneu:narrator")
    private val cast = listOf(
        CharacterVoice("Lâm Phong", listOf("Phong thiếu gia"), "vieneu:lam"),
        CharacterVoice("Tô Nhi", voiceId = "vieneu:to"),
        CharacterVoice("Vương Lâm", voiceId = "vieneu:vuong"),
        CharacterVoice("Klein", listOf("Chu Minh Thụy"), "vieneu:klein"),
        CharacterVoice("Audrey", voiceId = "vieneu:audrey"),
        CharacterVoice("Tiêu Viêm", voiceId = "vieneu:tieu"),
        CharacterVoice("Phong", voiceId = "vieneu:phong")
    )

    private fun plan(
        paragraph: String,
        previous: String? = null,
        settings: TtsSettings = this.settings,
        cast: List<CharacterVoice> = this.cast
    ): List<TtsSpeechPart> =
        SpeechPlanner.plan(listOf(paragraph), 0, listOfNotNull(previous), settings, cast)

    /** Người được gán giọng cho lời thoại của đoạn; `null` khi đọc bằng giọng thường. */
    private fun speakerOf(paragraph: String, previous: String? = null): String? {
        val voices = plan(paragraph, previous).mapNotNull { it.voiceId }.toSet()
        assertTrue("Một đoạn chỉ có một giọng nhân vật: $paragraph", voices.size <= 1)
        return voices.singleOrNull()?.let { voice -> cast.first { it.voiceId == voice }.name }
    }

    @Test
    fun `name before and after the quote`() {
        assertEquals("Lâm Phong", speakerOf("Lâm Phong nói: “Đi thôi.”"))
        assertEquals("Lâm Phong", speakerOf("“Đi thôi.” Lâm Phong nói."))
        assertEquals("Tô Nhi", speakerOf("- Đi thôi! - Tô Nhi nói."))
    }

    @Test
    fun `subjectless clause takes the clause before`() {
        assertEquals("Lâm Phong", speakerOf("Lâm Phong bước tới, cười nói: “Đi thôi.”"))
        assertEquals("Tô Nhi", speakerOf("“Đi thôi.” Tô Nhi ngẩng đầu, khẽ nói."))
    }

    @Test
    fun `the listener is not the speaker`() {
        assertEquals(null, speakerOf("Hắn nói với Lâm Phong: “Đi thôi.”"))
        assertEquals(null, speakerOf("“Đi thôi.” Hắn quay sang Tô Nhi nói."))
        assertEquals("Tô Nhi", speakerOf("Nghe Lâm Phong nói vậy, Tô Nhi đáp: “Được.”"))
    }

    @Test
    fun `longer name wins over the shorter one`() {
        assertEquals("Lâm Phong", speakerOf("Lâm Phong nói: “Đi thôi.”"))
        assertEquals("Phong", speakerOf("Phong nói: “Đi thôi.”"))
        assertEquals(null, speakerOf("Lâm Phong Vân nói: “Đi thôi.”"))
    }

    @Test
    fun `other names of a character use the same voice`() {
        assertEquals("Lâm Phong", speakerOf("Phong thiếu gia cười nói: “Đi thôi.”"))
        assertEquals("Klein", speakerOf("Chu Minh Thụy đáp: “Được.”"))
        assertEquals("Lâm Phong", speakerOf("Trưởng lão Lâm Phong lên tiếng: “Đủ rồi.”"))
    }

    @Test
    fun `two subjects keep the common voice`() {
        assertEquals(null, speakerOf("Lâm Phong và Tô Nhi đồng thanh nói: “Không được!”"))
        assertEquals(null, speakerOf("Lâm Phong, Tô Nhi đồng thanh nói: “Không được!”"))
        assertEquals(null, speakerOf("Lâm Phong cùng Tô Nhi nói: “Không được!”"))
    }

    @Test
    fun `name is read from the displayed text even when pronunciation changes it`() {
        val parts = SpeechPlanner.plan(
            sentences = listOf("Klein nói: “Đi thôi.”"),
            index = 0,
            previousParagraph = emptyList(),
            settings = settings,
            cast = cast,
            speak = { it.replace("Klein", "Clai") }
        )

        assertEquals(listOf(TtsSpeechPart("Clai nói:"), TtsSpeechPart("“Đi thôi.”", "vieneu:klein")), parts)
    }

    @Test
    fun `pronunciation rules do not change who speaks or what is dialogue`() {
        val parts = SpeechPlanner.plan(
            sentences = listOf("Klein nói: “Đi thôi.”"),
            index = 0,
            previousParagraph = emptyList(),
            settings = settings,
            cast = cast,
            speak = { it.replace("nói:", "bảo rằng").replace("“", "").replace("”", "") }
        )

        assertEquals(listOf(TtsSpeechPart("Klein bảo rằng"), TtsSpeechPart("Đi thôi.", "vieneu:klein")), parts)
    }

    @Test
    fun `character voice comes before female and common voices`() {
        val all = settings.copy(dialogueVoiceId = "vieneu:common", femaleDialogueVoiceId = "vieneu:female")
        fun voiceOf(paragraph: String) = plan(paragraph, settings = all).firstNotNullOf { it.voiceId }

        assertEquals("vieneu:to", voiceOf("Tô Nhi nói: “Đi thôi.”"))
        assertEquals("vieneu:female", voiceOf("Nàng nói: “Đi thôi.”"))
        assertEquals("vieneu:common", voiceOf("Hắn nói: “Đi thôi.”"))
    }

    @Test
    fun `voice of another engine or unassigned is ignored`() {
        val turbo = listOf(CharacterVoice("Lâm Phong", voiceId = "vieneu-turbo:x"), CharacterVoice("Tô Nhi"))

        assertFalse(SpeechPlanner.isNeeded(settings, turbo))
        assertTrue(plan("Lâm Phong nói: “Đi thôi.”", cast = turbo).isEmpty())
        assertFalse(SpeechPlanner.isNeeded(settings.copy(isAiVoice = false, voiceId = "local"), cast))
    }

    @Test
    fun `empty cast gives exactly the old parts`() {
        val all = settings.copy(
            dialogueVoiceId = "vieneu:common",
            femaleDialogueVoiceId = "vieneu:female",
            readsWithEmotion = true
        )
        val unassigned = cast.map { it.copy(voiceId = null) }
        CORPUS.forEach { sample ->
            val old = SpeechPlanner.plan(listOf(sample.paragraph), 0, listOfNotNull(sample.previous), all)
            assertEquals(old, plan(sample.paragraph, sample.previous, all, emptyList()))
            assertEquals(old, plan(sample.paragraph, sample.previous, all, unassigned))
        }
    }

    @Test
    fun `no dialogue in the corpus gets the wrong character`() {
        val wrong = ArrayList<String>()
        val missed = ArrayList<String>()
        var recognizable = 0
        var recognized = 0
        CORPUS.forEach { sample ->
            val actual = speakerOf(sample.paragraph, sample.previous)
            if (actual != null && actual != sample.speaker) wrong += "${sample.paragraph} -> $actual"
            if (sample.speaker != null) {
                recognizable++
                if (actual == sample.speaker) recognized++ else missed += sample.paragraph
            }
        }
        println("Nhận ra $recognized/$recognizable đoạn có người nói trong bảng, tổng ${CORPUS.size} đoạn")
        missed.forEach { println("  Bỏ sót: $it") }

        assertEquals(emptyList<String>(), wrong)
        assertTrue(CORPUS.size >= 40)
    }

    /** Một đoạn mẫu kèm người nói thật; `null` khi người nói không có trong bảng. */
    private class Sample(val speaker: String?, val paragraph: String, val previous: String? = null)

    private companion object {
        val CORPUS = listOf(
            Sample("Lâm Phong", "Lâm Phong lạnh lùng nói: “Cút ra ngoài.”"),
            Sample("Lâm Phong", "“Ngươi tìm ta có việc?” Lâm Phong hỏi."),
            Sample("Lâm Phong", "Lâm Phong khẽ cười: “Thú vị.”"),
            Sample("Lâm Phong", "“Thì ra là thế.” Lâm Phong gật đầu, nói."),
            Sample("Lâm Phong", "Lâm Phong nhìn Tô Nhi, cười nói: “Đừng sợ.”"),
            Sample("Lâm Phong", "“Đi,” Lâm Phong nói, “trời sắp tối rồi.”"),
            Sample("Tô Nhi", "Tô Nhi đỏ mặt, thấp giọng nói: “Đa tạ công tử.”"),
            Sample("Tô Nhi", "Tô Nhi vội vàng kêu lên: “Cẩn thận!”"),
            Sample("Tô Nhi", "“Huynh đi đâu vậy?” Tô Nhi hỏi."),
            Sample("Tô Nhi", "Cuối cùng Tô Nhi cũng mở miệng: “Ta đi với huynh.”"),
            Sample("Vương Lâm", "Vương Lâm trầm mặc hồi lâu rồi nói: “Được.”"),
            Sample("Vương Lâm", "“Đạo hữu xin dừng bước.” Vương Lâm chắp tay nói."),
            Sample("Klein", "Klein đẩy gọng kính, mỉm cười đáp: “Tất nhiên.”"),
            Sample("Klein", "“Quý cô, mời ngồi.” Klein lên tiếng."),
            Sample("Audrey", "Audrey chớp mắt, tò mò hỏi: “Ngài là ai?”"),
            Sample("Audrey", "“Thật sao?” Audrey thì thầm."),
            Sample("Tiêu Viêm", "Tiêu Viêm cười nhạt nói: “Ba mươi năm Hà Đông, ba mươi năm Hà Tây.”"),
            Sample("Tiêu Viêm", "- Ta không đi. - Tiêu Viêm đáp."),
            Sample("Lâm Phong", "“Muộn rồi.”", "Lâm Phong lắc đầu nói:"),
            Sample("Tô Nhi", "“Muộn rồi.”", "Tô Nhi nghẹn ngào nói:"),
            Sample("Lâm Phong", "Lâm Phong thở dài một tiếng, nói: “Thôi vậy.”"),
            Sample("Lâm Phong", "Lâm Phong sắc mặt trầm xuống, quát: “Lớn mật!”"),
            Sample("Lâm Phong", "Rồi Lâm Phong bảo: “Về đi.”"),
            Sample("Vương Lâm", "“Hừ!” Vương Lâm lạnh lùng quát."),
            Sample("Klein", "Klein im lặng vài giây, lẩm bẩm: “Lại là sương mù.”"),
            Sample(null, "“Bái kiến tông chủ!” Lâm Phong cười nói:"),
            Sample(null, "“Bái kiến tông chủ!” Lâm Phong phất tay, nói:"),
            Sample(null, "“Bái kiến tông chủ!” Lâm Phong quay đầu lại hỏi:"),
            Sample(null, "Tiêu Viêm nữ nhi cười nói: “Cha.”"),
            Sample(null, "Tiêu Viêm nhi tử cười nói: “Cha.”"),
            Sample(null, "Tiêu Viêm đồ đệ cười nói: “Vâng.”"),
            Sample(null, "Lâm Phong thủ hạ quát: “Cút!”"),
            Sample(null, "Lâm Phong sư muội cười nói: “Vâng.”"),
            Sample(null, "Lâm Phong vừa bước vào đã có người quát: “Đứng lại!”"),
            Sample(null, "Lâm Phong vừa đi thì nàng gọi: “Khoan.”"),
            Sample(null, "Lâm Phong trước mặt lão giả nói: “Tốt.”"),
            Sample(null, "Hắn nói với Lâm Phong: “Đi mau.”"),
            Sample(null, "Nàng nhìn Tiêu Viêm mà hỏi: “Ngươi thật muốn đi?”"),
            Sample(null, "Lâm Phong sư phụ trầm giọng nói: “Không được.”"),
            Sample(null, "Phụ thân Lâm Phong quát: “Nghịch tử!”"),
            Sample(null, "Lâm Phong bên cạnh lão giả cười nói: “Tiểu tử khá lắm.”"),
            Sample(null, "Lâm Phong để nàng nói: “Ta không biết.”"),
            Sample(null, "Lâm Phong bị Trương Vũ mắng: “Đồ phế vật!”"),
            Sample(null, "Lâm Phong nghe Trương Vũ nói: “Ngươi thua rồi.”"),
            Sample(null, "“Ngươi thua rồi.” Lâm Phong nghe vậy, cười đáp."),
            Sample(null, "“Ngươi là ai?” Lâm Phong đáp: “Người qua đường.” Trương Vũ hỏi."),
            Sample(null, "Lâm Phong hỏi xong thì im lặng. “Ta không biết.”"),
            Sample(null, "Tô Nhi lắc đầu: “Không.” Lâm Phong nói tiếp."),
            Sample(null, "Lâm Phong nói: “Đi.” Trương Vũ đáp: “Không đi.”"),
            Sample(null, "Lâm Phong nói: “Đi.” Nàng lắc đầu: “Không.”"),
            Sample(null, "“Đi.” Lâm Phong nói, Tô Nhi đáp: “Không.”"),
            Sample(null, "Trong tai Lâm Phong truyền đến tiếng nói: “Lại đây.”"),
            Sample(null, "Lâm Phong nhớ sư tôn từng nói: “Kiếm là mạng.”"),
            Sample(null, "Lâm Phong còn chưa nói, Trương Vũ đã cướp lời: “Để ta.”"),
            Sample(null, "Lâm Phong nhìn Trương Vũ cười nói: “Xin mời.”"),
            Sample(null, "Lâm Phong Nhi cười nói: “Ca ca.”"),
            Sample(null, "Mọi người nhìn Lâm Phong, bàn tán: “Là hắn.”"),
            Sample(null, "Cái gọi là “thiên tài” mà Lâm Phong nói chỉ là hư danh."),
            Sample(null, "Tiêu Viêm ca ca của nàng từng bảo: “Đợi ta.”"),
            Sample(null, "Đối với Lâm Phong, lão giả nói: “Cầm lấy.”"),
            Sample(null, "Lão giả vuốt râu nói: “Klein là một đứa trẻ ngoan.”")
        )
    }
}
