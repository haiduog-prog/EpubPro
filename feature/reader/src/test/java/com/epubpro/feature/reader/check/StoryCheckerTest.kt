package com.epubpro.feature.reader.check

import com.epubpro.domain.model.IndexedChapter
import com.epubpro.domain.model.IssueConfidence
import com.epubpro.domain.model.StoryIssue
import com.epubpro.domain.model.StoryIssueType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm thử việc soát lỗi file truyện, gồm cả những chương đúng dễ bị báo nhầm. */
class StoryCheckerTest {

    /**
     * Dựng chữ truyện riêng cho từng chương.
     *
     * @param seed Số làm cho mỗi chương một khác.
     * @param sentences Số câu.
     * @return Chữ của chương.
     */
    private fun story(seed: Int, sentences: Int = 40): String = (1..sentences).joinToString(" ") {
        "Hôm thứ $seed ấy, người giữ cửa thứ $it lặng lẽ thắp đèn rồi đi về phía rừng trúc."
    }

    /**
     * Soát một cuốn sách.
     *
     * @param chapters Tên và chữ từng chương.
     * @return Các phát hiện.
     */
    private fun check(chapters: List<Pair<String, String>>): List<StoryIssue> = StoryChecker().run {
        chapters.forEachIndexed { index, (title, text) -> add(IndexedChapter(index, title, text)) }
        finish()
    }

    /**
     * @param numbers Số các chương.
     * @return Sách có nội dung bình thường với các số chương đó.
     */
    private fun book(numbers: Iterable<Int>) = numbers.map { "Chương $it: Đêm $it" to story(it) }

    @Test
    fun `sach binh thuong khong bao gi`() {
        assertEquals(emptyList<StoryIssue>(), check(book(1..30)))
    }

    @Test
    fun `chuong trong va chuong trung noi dung`() {
        val chapters = book(1..12).toMutableList()
        chapters[4] = "Chương 5: Đêm 5" to "Chương 5: Đêm 5"
        chapters[8] = "Chương 9: Đêm 9" to story(3)
        val issues = check(chapters)
        assertEquals(listOf(StoryIssueType.EMPTY to 4, StoryIssueType.DUPLICATE_TEXT to 8), issues.map { it.type to it.chapterIndex })
        assertEquals(2, issues[1].relatedChapterIndex)
        assertEquals(IssueConfidence.HIGH, issues[1].confidence)
    }

    @Test
    fun `mat so, trung so va dao so`() {
        val gap = check(book((1..10) + (13..20))).single()
        assertEquals(StoryIssueType.GAP, gap.type)
        assertEquals(11 to 12, gap.first to gap.second)
        assertEquals(IssueConfidence.HIGH, gap.confidence)

        val twice = check(book(1..8) + ("Chương 8: Bản khác" to story(99)) + book(9..12)).single()
        assertEquals(StoryIssueType.DUPLICATE_NUMBER, twice.type)

        val swapped = check(book(listOf(1, 2, 3, 5, 4, 6, 7, 8, 9)))
        assertEquals(listOf(StoryIssueType.OUT_OF_ORDER), swapped.map { it.type })
    }

    @Test
    fun `chuong chia phan, quyen moi va ngoai truyen la dung`() {
        val chapters = book(1..5) +
            ("Chương 6 (1)" to story(61)) + ("Chương 6 (2)" to story(62)) + ("Chương 7 - Thượng" to story(71)) +
            ("Chương 7 - Hạ" to story(72)) + ("Ngoại truyện 1: Tuyết đầu mùa" to story(80, 5)) +
            ("Lời tác giả" to "Cảm ơn mọi người đã đọc.") + book(8..12) +
            (1..6).map { "Quyển 2 - Chương $it" to story(200 + it) }
        assertEquals(emptyList<StoryIssue>(), check(chapters))
    }

    @Test
    fun `chuong ngan bat thuong nhung khong bao chuong hoi ngan`() {
        val chapters = book(1..14).toMutableList()
        chapters[6] = "Chương 7: Đêm 7" to story(7, 6) + " Rồi hắn"
        chapters[10] = "Chương 11: Đêm 11" to story(11, 20)
        val issue = check(chapters).single()
        assertEquals(StoryIssueType.SHORT to 6, issue.type to issue.chapterIndex)
        assertEquals(IssueConfidence.HIGH, issue.confidence)
    }

    @Test
    fun `doan con chu Han nhung ten Han thi dung`() {
        val chapters = book(1..10).toMutableList()
        chapters[2] = chapters[2].first to story(3) + " Hắn tên là Lâm Phong (林风), người Thanh Vân (青云)."
        chapters[5] = chapters[5].first to story(6) + " 他慢慢地走进了那座古老的大殿，心中充满了不安。"
        val issue = check(chapters).single()
        assertEquals(StoryIssueType.HAN_TEXT to 5, issue.type to issue.chapterIndex)
        assertTrue(issue.excerpt.contains("他慢慢地走进了"))

        val chinese = (1..10).map { "第${it}章" to "他慢慢地走进了那座古老的大殿，心中充满了不安$it。".repeat(30) }
        assertTrue(check(chinese).none { it.type == StoryIssueType.HAN_TEXT || it.type == StoryIssueType.GAP })
    }

    @Test
    fun `quang cao giong nhau chi bao mot lan`() {
        val ad = " Truy cập truyenfull.vn để đọc truyện nhanh nhất nhé."
        val chapters = book(1..10).mapIndexed { index, (title, text) -> title to if (index in 3..6) text + ad else text }
        val issue = check(chapters).single()
        assertEquals(StoryIssueType.AD to 3, issue.type to issue.chapterIndex)
        assertEquals(4, issue.first)
    }

    @Test
    fun `bo qua chi co hieu luc cho dung noi dung`() {
        val chapters = book(1..14).toMutableList()
        chapters[6] = "Chương 7: Đêm 7" to story(7, 6)
        val first = check(chapters).single()
        // Thêm chương ở cuối không làm mất lần bỏ qua cũ.
        assertEquals(first.key, check(chapters + book(15..20)).single().key)
        chapters[6] = "Chương 7: Đêm 7" to story(7, 7)
        assertNotEquals(first.key, check(chapters).single().key)
    }

    @Test
    fun `trang bia khong ten khong thanh chuong trung so`() {
        val chapters = listOf("Chương 1" to "Tác phẩm của tác giả vô danh") + book(1..12)
        assertEquals(emptyList<StoryIssue>(), check(chapters))
    }

    @Test
    fun `doc so chuong tu ten`() {
        assertEquals(12, ChapterNumbers.numberOf("Chương 012: Đi", "", 3))
        assertEquals(5, ChapterNumbers.numberOf("第5章 出山", "", 9))
        assertEquals(null, ChapterNumbers.numberOf("1. Thông tin chung", "", 1))
        assertEquals(7, ChapterNumbers.numberOf("Đêm mưa", "Chương 7 Đêm mưa", 9))
        assertEquals(null, ChapterNumbers.numberOf("Đêm mưa", "Hắn nhớ lại chuyện ở chương 7 của quyển sách.", 9))
        assertFalse(ChapterNumbers.isPart("Chương 5: Thương Hà"))
        assertTrue(ChapterNumbers.isPart("Chương 5: Đại chiến (hạ)"))
    }
}
