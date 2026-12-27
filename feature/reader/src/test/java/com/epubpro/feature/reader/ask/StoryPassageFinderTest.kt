package com.epubpro.feature.reader.ask

import com.epubpro.domain.model.IndexedChapter
import com.epubpro.domain.model.ReadChapter
import com.epubpro.domain.model.ReadRange
import com.epubpro.domain.model.TtsChunk
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm thử việc tìm đoạn chỉ trong phần đã đọc. */
class StoryPassageFinderTest {
    private val filler = "Gió thổi qua sân vắng, lá khô bay lả tả khắp bậc thềm đá cũ kỹ của ngọn núi này."

    /** Truyện mẫu: chương 0–2 đã đọc trọn, chương 3 đọc dở, bí mật nằm ở cuối chương 3 và chương 4. */
    private val story = listOf(
        listOf(filler, "Lâm Phong lên núi bái sư, mang theo thanh kiếm gãy của cha.", filler),
        listOf(filler, "Tô Vũ đứng ở cổng sơn môn, tay cầm đèn lồng đỏ.", filler),
        listOf("Lâm Phong và Tô Vũ cùng luyện kiếm suốt mùa đông.", filler, filler),
        listOf("Lâm Phong hỏi về thanh kiếm gãy.", filler, filler, "Tô Vũ chính là người đã bẻ gãy thanh kiếm."),
        listOf("Tô Vũ thú nhận mình là gián điệp của Ma giáo.", filler)
    )
    private val loaded = ArrayList<Int>()

    /**
     * Tìm trong truyện mẫu.
     *
     * @param question Câu hỏi.
     * @param read Phần đã đọc.
     * @param isIndexed `false` để giả lập bản Convert, không dùng được chỉ mục.
     * @return Kết quả.
     */
    private fun find(question: String, read: Map<Int, ReadChapter> = readUntil(3, 1.0), isIndexed: Boolean = true) =
        runBlocking {
            StoryPassageFinder(
                chapterTitle = { "Chương ${it + 1}" },
                loadSentences = { index ->
                    loaded += index
                    story[index].mapIndexed { paragraph, text -> TtsChunk(paragraph, paragraph, text) }
                },
                indexedChapters = if (isIndexed) {
                    { range ->
                        range.filter { it in story.indices }.map { IndexedChapter(it, "", story[it].joinToString(" ")) }.asFlow()
                    }
                } else {
                    null
                }
            ).find(StoryQuery.of(question), read)
        }

    /**
     * Đọc trọn các chương trước rồi đọc dở một chương.
     *
     * @param chapter Chương đang đọc.
     * @param position Đã đọc tới đâu trong chương đó.
     * @return Phần đã đọc.
     */
    private fun readUntil(chapter: Int, position: Double): Map<Int, ReadChapter> =
        (0 until chapter).associateWith { ReadChapter(it, "", listOf(ReadRange.WHOLE_CHAPTER)) } +
            (chapter to ReadChapter(chapter, "", listOf(ReadRange(0.0, position))))

    @Test
    fun `nothing unread is ever returned`() {
        listOf(true, false).forEach { isIndexed ->
            listOf("Tô Vũ là ai?", "Ai bẻ gãy thanh kiếm?", "Tô Vũ có phải gián điệp không?").forEach { question ->
                val found = find(question, isIndexed = isIndexed).passages
                assertTrue(question, found.isNotEmpty())
                assertTrue(found.toString(), found.none { "gián điệp" in it.text || "chính là" in it.text })
            }
        }
        assertFalse("chương chưa đọc không được nạp", 4 in loaded)
    }

    @Test
    fun `the secret shows up once its page is read`() {
        val found = find("Ai bẻ gãy thanh kiếm?", readUntil(3, 4.0)).passages

        assertTrue(found.any { "chính là" in it.text })
    }

    @Test
    fun `skipped chapters are not treated as read`() {
        val found = find("Tô Vũ là ai?", readUntil(3, 1.0) - 1)

        assertTrue(found.passages.none { it.chapterIndex == 1 })
    }

    @Test
    fun `the first time is certain only when everything before it was read`() {
        val sure = find("Tô Vũ xuất hiện lần đầu ở đâu?")
        assertEquals(1, sure.passages.first().chapterIndex)
        assertEquals("S1", sure.passages.first().id)
        assertTrue(sure.isCoverageComplete)

        val unsure = find("Tô Vũ xuất hiện lần đầu ở đâu?", readUntil(3, 1.0) - 0)
        assertEquals(1, unsure.passages.first().chapterIndex)
        assertFalse(unsure.isCoverageComplete)
    }

    @Test
    fun `the latest mention comes first when asked`() {
        assertEquals(3, find("Lần gần nhất Lâm Phong nhắc tới là khi nào?").passages.first().chapterIndex)
    }

    @Test
    fun `an open question returns the last things read`() {
        val found = find("Chuyện gì vừa xảy ra?").passages

        assertEquals(setOf(2, 3), found.map { it.chapterIndex }.toSet())
        assertEquals("Lâm Phong hỏi về thanh kiếm gãy.", found.last().text)
    }

    @Test
    fun `an unrelated question finds nothing`() {
        assertTrue(find("Hoàng đế nước Sở băng hà năm nào?").passages.isEmpty())
    }

    @Test
    fun `read parts follow a chapter that moved and drop one that is gone`() {
        val saved = mapOf(
            0 to ReadChapter(0, "Chương 1", listOf(ReadRange.WHOLE_CHAPTER)),
            1 to ReadChapter(1, "Chương 2", listOf(ReadRange.WHOLE_CHAPTER)),
            2 to ReadChapter(2, "Chương 3", listOf(ReadRange.WHOLE_CHAPTER))
        )

        val aligned = alignWithChapters(saved, listOf("Lời tựa", "Chương 1", "Chương 2"))

        assertEquals(setOf(1, 2), aligned.keys)
        assertEquals("Chương 1", aligned.getValue(1).chapterTitle)
    }
}
