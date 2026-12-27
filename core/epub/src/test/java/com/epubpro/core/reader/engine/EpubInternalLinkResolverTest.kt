package com.epubpro.core.reader.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Kiểm thử đơn vị cho [EpubInternalLinkResolver].
 */
class EpubInternalLinkResolverTest {

    private val chapters = listOf(
        EpubChapterHeader(0, "Mục lục", "OEBPS/Text/toc.xhtml"),
        EpubChapterHeader(1, "Chương 1", "OEBPS/Text/ch01.xhtml"),
        EpubChapterHeader(2, "Chương 2", "OEBPS/Text/ch02.xhtml"),
        EpubChapterHeader(3, "Phụ lục", "OEBPS/Notes/appendix 1.xhtml")
    )

    @Test
    fun resolvesSiblingRelativeChapterLink() {
        val result = EpubInternalLinkResolver.resolve(
            href = "ch02.xhtml",
            currentEntryName = "OEBPS/Text/toc.xhtml",
            chapters = chapters
        )
        assertEquals(EpubLinkTarget.InternalChapter(chapterIndex = 2, fragment = null), result)
    }

    @Test
    fun resolvesParentDirectoryRelativeLinkWithFragmentAndEncodedSpace() {
        val result = EpubInternalLinkResolver.resolve(
            href = "../Notes/appendix%201.xhtml#note-3",
            currentEntryName = "OEBPS/Text/ch01.xhtml",
            chapters = chapters
        )
        assertEquals(EpubLinkTarget.InternalChapter(chapterIndex = 3, fragment = "note-3"), result)
    }

    @Test
    fun resolvesSameChapterFragmentLink() {
        val result = EpubInternalLinkResolver.resolve(
            href = "#footnote_1",
            currentEntryName = "OEBPS/Text/ch01.xhtml",
            chapters = chapters
        )
        assertEquals(EpubLinkTarget.SameChapterFragment("footnote_1"), result)
    }

    @Test
    fun resolvesExternalHttpAndHttpsLinks() {
        assertEquals(
            EpubLinkTarget.ExternalUrl("https://example.com/book"),
            EpubInternalLinkResolver.resolve("https://example.com/book", "OEBPS/Text/ch01.xhtml", chapters)
        )
        assertEquals(
            EpubLinkTarget.ExternalUrl("http://example.com"),
            EpubInternalLinkResolver.resolve("http://example.com", "OEBPS/Text/ch01.xhtml", chapters)
        )
    }

    @Test
    fun rejectsDangerousAndUnknownSchemes() {
        assertNull(EpubInternalLinkResolver.resolve("javascript:alert(1)", "OEBPS/Text/ch01.xhtml", chapters))
        assertNull(EpubInternalLinkResolver.resolve("file:///etc/passwd", "OEBPS/Text/ch01.xhtml", chapters))
        assertNull(EpubInternalLinkResolver.resolve("content://secret/1", "OEBPS/Text/ch01.xhtml", chapters))
        assertNull(EpubInternalLinkResolver.resolve("intent://scan/#Intent;end", "OEBPS/Text/ch01.xhtml", chapters))
        assertNull(EpubInternalLinkResolver.resolve("mailto:test@example.com", "OEBPS/Text/ch01.xhtml", chapters))
    }

    @Test
    fun returnsNullWhenTargetChapterDoesNotExist() {
        assertNull(
            EpubInternalLinkResolver.resolve("missing.xhtml#sec1", "OEBPS/Text/ch01.xhtml", chapters)
        )
    }

    @Test
    fun fallsBackToUniqueFileNameWhenRelativePathIsMalformed() {
        val result = EpubInternalLinkResolver.resolve(
            href = "ch02.xhtml#part-a",
            currentEntryName = "OEBPS/Notes/appendix 1.xhtml",
            chapters = chapters
        )
        assertEquals(EpubLinkTarget.InternalChapter(chapterIndex = 2, fragment = "part-a"), result)
    }
}
