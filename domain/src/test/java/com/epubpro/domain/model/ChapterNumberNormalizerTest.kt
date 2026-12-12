package com.epubpro.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Kiểm thử đơn vị cho [ChapterNumberNormalizer] — đảm bảo ánh xạ chuẩn hai chiều giữa
 * chỉ số chương 0-based của EPUB (có hoặc không có bìa/mục lục) và số chương 1-based của backend.
 */
class ChapterNumberNormalizerTest {

    @Test
    fun epubWithCoverAndTocNormalizesFirstContentChapterToOne() {
        val chapters = listOf(
            ChapterDescriptor(0, "Bìa sách", "OEBPS/cover.xhtml"),
            ChapterDescriptor(1, "Mục lục", "OEBPS/toc.xhtml"),
            ChapterDescriptor(2, "Chương 1: Khởi đầu", "OEBPS/ch001.xhtml"),
            ChapterDescriptor(3, "Chương 2: Lên đường", "OEBPS/ch002.xhtml")
        )

        assertEquals(2, ChapterNumberNormalizer.countLeadingFrontMatter(chapters))
        assertEquals(2, ChapterNumberNormalizer.countContentChapters(chapters))
        assertEquals(1, ChapterNumberNormalizer.toCanonicalChapterNumber(chapters, 2))
        assertEquals(2, ChapterNumberNormalizer.toCanonicalChapterNumber(chapters, 3))
        assertEquals(2, ChapterNumberNormalizer.toEpubChapterIndex(chapters, 1))
        assertEquals(3, ChapterNumberNormalizer.toEpubChapterIndex(chapters, 2))
    }

    @Test
    fun epubWithUntitledChaptersUsesFrontMatterOffset() {
        val chapters = listOf(
            ChapterDescriptor(0, "Cover", "Text/cover.xhtml"),
            ChapterDescriptor(1, "Giới thiệu", "Text/info.xhtml"),
            ChapterDescriptor(2, "Ngày đầu tiên", "Text/section01.xhtml"),
            ChapterDescriptor(3, "Đêm mưa", "Text/section02.xhtml")
        )

        assertEquals(2, ChapterNumberNormalizer.countLeadingFrontMatter(chapters))
        assertEquals(1, ChapterNumberNormalizer.toCanonicalChapterNumber(chapters, 2))
        assertEquals(2, ChapterNumberNormalizer.toCanonicalChapterNumber(chapters, 3))
        assertEquals(2, ChapterNumberNormalizer.toEpubChapterIndex(chapters, 1))
        assertEquals(3, ChapterNumberNormalizer.toEpubChapterIndex(chapters, 2))
    }

    @Test
    fun parsesVietnameseEnglishAndChineseChapterTitles() {
        assertEquals(12, ChapterNumberNormalizer.parseExplicitChapterNumber("Chương 12: Bí mật cổ đại"))
        assertEquals(105, ChapterNumberNormalizer.parseExplicitChapterNumber("Quyển 2 - Chương 105"))
        assertEquals(7, ChapterNumberNormalizer.parseExplicitChapterNumber("Chapter 7 - The Gate"))
        assertEquals(42, ChapterNumberNormalizer.parseExplicitChapterNumber("第42章 破境"))
        assertEquals(3, ChapterNumberNormalizer.parseExplicitChapterNumber("Hồi 003: Gặp gỡ"))
        assertNull(ChapterNumberNormalizer.parseExplicitChapterNumber("Lời nói đầu"))
    }

    @Test
    fun plainEpubWithoutFrontMatterFallsBackToIndexPlusOne() {
        val chapters = listOf(
            ChapterDescriptor(0, "Khởi đầu", "ch1.xhtml"),
            ChapterDescriptor(1, "Tiếp diễn", "ch2.xhtml")
        )

        assertEquals(0, ChapterNumberNormalizer.countLeadingFrontMatter(chapters))
        assertEquals(1, ChapterNumberNormalizer.toCanonicalChapterNumber(chapters, 0))
        assertEquals(2, ChapterNumberNormalizer.toCanonicalChapterNumber(chapters, 1))
        assertEquals(0, ChapterNumberNormalizer.toEpubChapterIndex(chapters, 1))
        assertEquals(1, ChapterNumberNormalizer.toEpubChapterIndex(chapters, 2))
    }

    @Test
    fun buildAnchorTextCollapsesWhitespaceAndTruncates() {
        assertNull(ChapterNumberNormalizer.buildAnchorText("   \n\t "))
        assertEquals(
            "Hàn Lập khẽ nhíu mày nhìn lên bầu trời.",
            ChapterNumberNormalizer.buildAnchorText("  Hàn Lập   khẽ nhíu mày\nnhìn lên bầu trời.  ")
        )
        val longText = "a".repeat(120)
        assertEquals(80, ChapterNumberNormalizer.buildAnchorText(longText)?.length)
    }
}
