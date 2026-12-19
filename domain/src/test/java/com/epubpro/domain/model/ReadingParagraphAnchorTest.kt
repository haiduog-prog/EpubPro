package com.epubpro.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Kiểm thử tách đoạn theo chuẩn web Reader và công thức tính/khôi phục mốc đoạn.
 */
class ReadingParagraphAnchorTest {

    @Test
    fun splitsOnBlankLinesAndKeepsSingleNewlinesInsideParagraph() {
        val content = "\r\n  Chương 2\r\n\r\nDòng một\ndòng hai\n \t\n\nĐoạn ba  \n"

        val paragraphs = ReaderParagraphSegmenter.splitParagraphs(content)

        assertEquals(listOf("Chương 2", "Dòng một\ndòng hai", "Đoạn ba"), paragraphs)
    }

    @Test
    fun emojiOnlyBlocksAreNotCountedButSeparatorsAre() {
        val content = "Mở đầu\n\n🌸 ☀ ✨\n\n***\n\nKết"

        val blocks = ReaderParagraphSegmenter.splitBlocks(content)

        assertEquals(listOf(0, null, 1, 2), blocks.map { it.paragraphIndex })
        assertEquals(listOf("Mở đầu", "***", "Kết"), ReaderParagraphSegmenter.splitParagraphs(content))
    }

    /** Dòng trống chứa NBSP/khoảng trắng Unicode vẫn tách đoạn như `\s` của JavaScript. */
    @Test
    fun unicodeWhitespaceBlankLineSplitsParagraphs() {
        val content = "Một\n\u00A0\u3000\nHai\n\u2028\n\u00A0\u2003"

        assertEquals(listOf("Một", "Hai"), ReaderParagraphSegmenter.splitParagraphs(content))
    }

    @Test
    fun emptyContentHasNoParagraphs() {
        assertEquals(emptyList<ReaderTextBlock>(), ReaderParagraphSegmenter.splitBlocks(" \r\n "))
    }

    private val bounds = listOf(
        ParagraphBounds(top = 16f, height = 100f),
        ParagraphBounds(top = 130f, height = 200f),
        ParagraphBounds(top = 344f, height = 50f)
    )

    @Test
    fun computesAnchorAtReadingLine() {
        val anchor = ReadingParagraphAnchorCalculator.computeAnchor(readingLine = 230f, bounds = bounds)

        assertEquals(1, anchor?.index)
        assertEquals(0.5f, anchor!!.offset, 0.0001f)
    }

    @Test
    fun startOfChapterAndPastEndUseSpecialAnchors() {
        assertEquals(ReadingParagraphAnchor.START, ReadingParagraphAnchorCalculator.computeAnchor(8f, bounds))
        assertEquals(
            ReadingParagraphAnchor(index = 2, offset = 1f),
            ReadingParagraphAnchorCalculator.computeAnchor(500f, bounds)
        )
        assertNull(ReadingParagraphAnchorCalculator.computeAnchor(100f, emptyList()))
    }

    @Test
    fun restoresAnchorToReadingLineAndRoundTrips() {
        val anchor = ReadingParagraphAnchor(index = 1, offset = 0.25f)

        val target = ReadingParagraphAnchorCalculator.resolveScrollTarget(anchor, bounds, readingLineOffset = 8f)

        assertEquals(172f, target!!, 0.0001f)
        assertEquals(anchor, ReadingParagraphAnchorCalculator.computeAnchor(target + 8f, bounds))
    }

    @Test
    fun restoreHandlesChapterStartAndMissingParagraph() {
        assertEquals(0f, ReadingParagraphAnchorCalculator.resolveScrollTarget(ReadingParagraphAnchor.START, bounds, 8f))
        assertEquals(
            386f,
            ReadingParagraphAnchorCalculator.resolveScrollTarget(ReadingParagraphAnchor(9, 0.3f), bounds, 8f)!!,
            0.0001f
        )
    }

    @Test
    fun fromNullableFollowsServerRules() {
        assertNull(ReadingParagraphAnchor.fromNullable(null, 0.4f))
        assertEquals(ReadingParagraphAnchor(30, 0f), ReadingParagraphAnchor.fromNullable(30, null))
        assertEquals(ReadingParagraphAnchor(3, 1f), ReadingParagraphAnchor.fromNullable(3, 1.7f))
    }
}
