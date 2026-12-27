package com.epubpro.feature.reader.recap

import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule
import com.epubpro.domain.model.TtsChunk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm thử chọn câu nhắc lại, cắt chữ trước trang đang xem và điều kiện hiện thẻ quay lại. */
class StoryRecapBuilderTest {

    private val first = "Lâm Phong mang thanh kiếm gãy rời khỏi sơn môn trong đêm."
    private val second = "Trưởng lão phát hiện mật thất đã bị phá tung từ bên trong."
    private val third = "Một phong thư lạ được đặt ngay ngắn trên bàn đá lạnh."
    private val fourth = "Bến đò phía nam vắng lặng suốt mấy ngày mưa dầm liên tiếp."
    private val fifth = "Người lái đò già giữ nửa đồng tiền cổ trong tay áo rách."
    private val beforeLast = "Trời sắp sáng thì thuyền cập bờ bên kia."
    private val last = "Phong bước lên bờ và ngoái nhìn dòng nước."

    /**
     * Tạo chương mà mỗi câu là một đoạn riêng.
     *
     * @param title Tên chương.
     * @param texts Các câu.
     * @return Chương dùng cho bài test.
     */
    private fun chapter(title: String, vararg texts: String) = RecapChapter(
        title,
        texts.mapIndexed { index, text -> TtsChunk(id = index, paragraphIndex = index, text = text) }
    )

    @Test
    fun `quotes sentences in story order with at most three per chapter`() {
        val recap = StoryRecapBuilder.build(
            listOf(
                chapter("Một", first, second, third, fourth, fifth),
                chapter("Hai", "Quán trọ ven đường treo đèn lồng đỏ suốt cả đêm dài.", beforeLast, last)
            )
        )!!

        assertEquals(listOf("Một", "Hai"), recap.sections.map { it.title })
        val picked = recap.sections.first().sentences
        assertEquals(3, picked.size)
        val story = listOf(first, second, third, fourth, fifth)
        assertEquals(picked.sortedBy { story.indexOf(it) }, picked)
        assertEquals(listOf(beforeLast, last), recap.latest)
        assertFalse(recap.sections.any { section -> section.sentences.any { it in recap.latest } })
        assertEquals(
            recap.sections.flatMap { it.sentences } + recap.latest,
            recap.spokenSentences(ContentFilterPreferences(isFilterEnabled = false))
        )
    }

    @Test
    fun `speaks with pronunciation rules and keeps the shown text`() {
        val recap = StoryRecap(listOf(RecapSection("Một", listOf("Hắn mất nửa HP."))), listOf("HP còn rất ít."))
        val preferences = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf(
                ContentFilterRule(pattern = "HP", replacement = "hát pê", isSpeechOnly = true),
                ContentFilterRule(pattern = "Hắn", replacement = "Nàng")
            )
        )

        assertEquals(listOf("Hắn mất nửa hát pê.", "hát pê còn rất ít."), recap.spokenSentences(preferences))
        assertEquals(listOf("Hắn mất nửa HP."), recap.sections.single().sentences)
        assertEquals(listOf("HP còn rất ít."), recap.latest)
    }

    @Test
    fun `returns nothing without enough text`() {
        assertNull(StoryRecapBuilder.build(emptyList()))
        assertNull(StoryRecapBuilder.build(listOf(chapter("Một", beforeLast, last))))
        assertNull(StoryRecapBuilder.build(listOf(chapter("Một", first, "Ngắn quá.", beforeLast, last))))
    }

    @Test
    fun `skips dialogue repeated ideas and the closing sentences`() {
        val dialogue = "“Ngươi mang thanh kiếm gãy đi đâu giữa đêm khuya thế này?”"
        val dash = "- Trưởng lão đã đợi ngươi ở đại điện từ sáng sớm hôm nay."
        val repeat = "Lâm Phong mang thanh kiếm gãy rời khỏi sơn môn ngay trong đêm."
        val recap = StoryRecapBuilder.build(
            listOf(chapter("Một", first, dialogue, repeat, dash, second, third, last, beforeLast, last))
        )

        assertNotNull(recap)
        val picked = recap!!.sections.flatMap { it.sentences }
        assertFalse(dialogue in picked)
        assertFalse(dash in picked)
        assertFalse(first in picked && repeat in picked)
        assertFalse(last in picked)
    }

    @Test
    fun `never quotes the chapter heading`() {
        val recap = StoryRecapBuilder.build(
            listOf(
                chapter("Chương 4: Lâm Phong rời khỏi sơn môn.", "Chương 4: Lâm Phong rời khỏi sơn môn", first, second),
                chapter("Bến đò phía nam vắng lặng", "Chương 5: Lâm Phong tìm bến đò phía nam", third, beforeLast, last)
            )
        )!!

        assertEquals(listOf(first, second, third), recap.sections.flatMap { it.sentences })
    }

    @Test
    fun `never takes text from the page being read`() {
        val html = "<body><p>Đoạn đầu đã đọc xong.</p>" +
            "<p>Câu một nằm trang trước. Câu hai vắt sang trang đang xem.</p><p>Đoạn chưa đọc.</p></body>"
        val all = StoryRecapBuilder.sentences(html, ContentFilterPreferences())
        val firstEnd = all[1].endFraction

        fun read(paragraph: Int, fraction: Float) =
            StoryRecapBuilder.sentencesBeforePage(all, paragraph, fraction).map { it.text }

        assertEquals(emptyList<String>(), read(0, 0f))
        assertEquals(listOf("Đoạn đầu đã đọc xong."), read(1, 0f))
        assertEquals(listOf("Đoạn đầu đã đọc xong."), read(1, firstEnd - 0.05f))
        assertEquals(listOf("Đoạn đầu đã đọc xong.", "Câu một nằm trang trước."), read(1, firstEnd))
        assertEquals(listOf("Đoạn đầu đã đọc xong.", "Câu một nằm trang trước."), read(1, 0.9f))
    }

    @Test
    fun `offers the card only after a real break`() {
        val day = 24L * 60 * 60 * 1000
        val now = 100 * day
        fun days(lastReadAt: Long, updatedAt: Long = 0L, requested: Boolean = false, atStart: Boolean = false) =
            daysAwayForComeBack(lastReadAt, updatedAt, now, requested, atStart)

        assertEquals(5, days(now - 5 * day))
        assertEquals(2, days(now - 9 * day, updatedAt = now - 2 * day))
        assertNull("chưa đủ hai ngày", days(now - 2 * day + 1))
        assertNull("chưa từng đọc", days(0L))
        assertNull("mở tới chỗ chỉ định", days(now - 5 * day, requested = true))
        assertNull("đầu sách", days(now - 5 * day, atStart = true))
    }

    /** Câu trích và "Người này là ai?" bỏ cả đoạn khớp quy tắc, không đổi chỉ số các đoạn sau. */
    @Test
    fun wholeParagraphRulesDropTheParagraphWithoutShiftingIndexes() {
        val rules = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf(ContentFilterRule(pattern = "Cầu phiếu. Cảm ơn.", isWholeParagraph = true))
        )

        val sentences = StoryRecapBuilder.sentences("<p>Cầu phiếu. Cảm ơn.</p><p>Cảm ơn.</p>", rules)

        assertEquals(listOf("", "", "Cảm ơn."), sentences.map { it.text })
        assertEquals(listOf(0, 0, 1), sentences.map { it.paragraphIndex })
    }
}
