package com.epubpro.core.database.repository

import com.epubpro.domain.model.IssueConfidence
import com.epubpro.domain.model.ReadRange
import com.epubpro.domain.model.StoryAnswerPart
import com.epubpro.domain.model.StoryCheck
import com.epubpro.domain.model.StoryIssue
import com.epubpro.domain.model.StoryIssueStatus
import com.epubpro.domain.model.StoryIssueType
import com.epubpro.domain.model.StoryPassage
import com.epubpro.domain.model.StoryQuestion
import org.junit.Assert.assertEquals
import org.junit.Test

/** Kiểm thử việc ghi ra chữ rồi đọc lại phần đã đọc, câu hỏi và kết quả soát. */
class StoryInsightCodecTest {
    @Test
    fun `ranges survive saving, broken pairs are dropped`() {
        val ranges = listOf(ReadRange(0.0001, 2.5), ReadRange(7.0, ReadRange.CHAPTER_END))

        assertEquals(ranges, decodeRanges(encodeRanges(ranges)))
        assertEquals(listOf(ReadRange(1.0, 2.0)), decodeRanges("x;1.0:2.0;3:y;"))
        assertEquals(emptyList<ReadRange>(), decodeRanges(""))
    }

    @Test
    fun `question keeps passages and sourced answer`() {
        val question = StoryQuestion(
            id = 3,
            bookId = "b1",
            question = "Ai giữ \"kiếm gãy\"?",
            passages = listOf(StoryPassage("S1", 4, "Chương 5", 12, 0.25f, "Lâm Phong giữ\nkiếm gãy.")),
            answer = listOf(StoryAnswerPart("Lâm Phong.", listOf("S1"))),
            isAskedAi = true,
            isAboutFirstTime = true,
            askedAt = 9L
        )

        assertEquals(question, toQuestion(toEntity(question)))
    }

    @Test
    fun `check keeps issues and skips types from a newer app`() {
        val issue = StoryIssue(
            "k", StoryIssueType.GAP, 4, "Chương 5", "", 6, 8, null, IssueConfidence.MEDIUM, StoryIssueStatus.IGNORED
        )
        val check = StoryCheck("b1", "sig", 9, listOf(issue, issue.copy(key = "d", relatedChapterIndex = 2)), 5L)
        val row = toEntity(check)

        assertEquals(check, toCheck(row))
        assertEquals(1, toCheck(row.copy(issues = row.issues.replaceFirst("GAP", "FUTURE"))).issues.size)
    }
}
