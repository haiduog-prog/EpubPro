package com.epubpro.feature.reader.check

import com.epubpro.domain.model.IssueConfidence
import com.epubpro.domain.model.StoryIssue
import com.epubpro.domain.model.StoryIssueType
import org.junit.Assert.assertEquals
import org.junit.Test

/** Kiểm thử việc che đoạn trích ở phần chưa đọc. */
class StoryCheckStateTest {
    private fun issue(chapter: Int) =
        StoryIssue("k$chapter", StoryIssueType.AD, chapter, "Chương", "đoạn trích", confidence = IssueConfidence.LOW)

    /** Đọc chương 1 rồi nhảy tới chương 10: chương 2 tới 9 đứng trước chỗ đang đọc nhưng vẫn chưa đọc. */
    @Test
    fun chaptersSkippedOverStayHidden() {
        val state = StoryCheckState(readChapters = setOf(0, 9))
        assertEquals((1..8) + 10, (0..10).filter { state.hidesExcerpt(issue(it)) })
    }
}
