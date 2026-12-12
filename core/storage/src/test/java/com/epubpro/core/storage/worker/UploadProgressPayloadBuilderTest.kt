package com.epubpro.core.storage.worker

import com.epubpro.domain.model.ChapterDescriptor
import com.epubpro.domain.model.ChapterNumberNormalizer
import com.epubpro.domain.model.ReadingProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Kiểm thử [buildUploadProgressPayload]: số chương phải chuẩn hóa theo [ChapterNumberNormalizer]
 * thay vì `chapterIndex + 1`.
 */
class UploadProgressPayloadBuilderTest {

    private val descriptors = listOf(
        ChapterDescriptor(index = 0, title = "Cover"),
        ChapterDescriptor(index = 1, title = "Mục lục"),
        ChapterDescriptor(index = 2, title = "Nội dung mở đầu"),
        ChapterDescriptor(index = 3, title = "Nội dung tiếp theo"),
        ChapterDescriptor(index = 4, title = "Nội dung nữa")
    )

    private fun progress(chapterIndex: Int) = ReadingProgress(
        bookId = "b1",
        currentCfi = "p:0",
        chapterIndex = chapterIndex,
        progressPercentage = 0.4f,
        totalChapters = descriptors.size,
        updatedAt = 1234L
    )

    @Test
    fun usesNormalizedChapterNumberInsteadOfIndexPlusOne() {
        val payload = buildUploadProgressPayload(
            descriptors = descriptors,
            progress = progress(chapterIndex = 3),
            book = null,
            bookId = "b1",
            novelId = "n1"
        )

        assertNotNull(payload)
        val expected = ChapterNumberNormalizer.toCanonicalChapterNumber(descriptors, 3)
        assertEquals(expected, payload!!.chapterNumber)
        assertNotEquals(4, payload.chapterNumber)
        assertEquals(ChapterNumberNormalizer.countContentChapters(descriptors), payload.totalChapters)
        assertEquals("online:n1", payload.syncKey)
        assertEquals(1234L, payload.updatedAt)
    }

    @Test
    fun returnsNullWhenHeadersAreEmpty() {
        val payload = buildUploadProgressPayload(
            descriptors = emptyList(),
            progress = progress(chapterIndex = 3),
            book = null,
            bookId = "b1",
            novelId = "n1"
        )

        assertNull(payload)
    }
}
