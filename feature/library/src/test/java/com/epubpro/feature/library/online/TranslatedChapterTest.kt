package com.epubpro.feature.library.online

import com.epubpro.domain.model.OnlineChapterSummary
import com.epubpro.domain.model.OnlineNovelDetail
import org.junit.Assert.assertEquals
import org.junit.Test

class TranslatedChapterTest {

    private val detail = OnlineNovelDetail(
        novelId = "n",
        title = "A",
        author = "B",
        totalChapters = 2,
        translatedChapters = 1,
        chapters = listOf(OnlineChapterSummary(1, "Một", "completed"), OnlineChapterSummary(2, "Hai"))
    )

    /** Dịch chương mới thì số đếm tăng một; dịch lại chương đã dịch thì giữ nguyên. */
    @Test
    fun countsOnlyNewlyTranslatedChapters() {
        val afterNew = detail.withTranslatedChapter(OnlineChapterSummary(2, "Hai", "completed", wordCount = 50))
        assertEquals(2, afterNew.translatedChapters)
        assertEquals(50, afterNew.chapters[1].wordCount)

        val afterRepeat = detail.withTranslatedChapter(OnlineChapterSummary(1, "Một mới", "completed"))
        assertEquals(1, afterRepeat.translatedChapters)
        assertEquals("Một mới", afterRepeat.chapters[0].chapterTitle)
    }
}
