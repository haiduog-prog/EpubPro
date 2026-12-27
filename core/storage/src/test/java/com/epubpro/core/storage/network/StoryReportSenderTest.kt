package com.epubpro.core.storage.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** Kiểm thử mã góp ý: cùng một lỗi chỉ thành một góp ý. */
class StoryReportSenderTest {
    private val report = StoryReport("kiem-lai", 7, "Trích", "Ghi chú", "SHORT:1:2:")

    @Test
    fun `cung loi thi cung ma, khac nguoi hay khac ban thi khac ma`() {
        val id = StoryReportSender.reportId("u1", report)
        assertEquals(id, StoryReportSender.reportId("u1", report.copy(note = "Khác")))
        assertNotEquals(id, StoryReportSender.reportId("u2", report))
        assertNotEquals(id, StoryReportSender.reportId("u1", report.copy(issueKey = "SHORT:1:3:")))
        assertNotEquals(id, StoryReportSender.reportId("u1", report.copy(chapterNumber = 8)))
        assertEquals(36, id.length)
    }
}
