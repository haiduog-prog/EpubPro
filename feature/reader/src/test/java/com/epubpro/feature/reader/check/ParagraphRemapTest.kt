package com.epubpro.feature.reader.check

import com.epubpro.core.reader.tts.EpubParagraphPosition
import org.junit.Assert.assertEquals
import org.junit.Test

/** Kiểm thử việc dời vị trí khi một chương được thay. */
class ParagraphRemapTest {
    private val old = listOf("Tên", "Một", "Ừ.", "Hai", "Ừ.", "Ba", "Bốn")

    @Test
    fun `doan con nguyen thi giu ca phan doan`() {
        val remap = ParagraphRemap(old, listOf("Tên", "Thêm A", "Thêm B") + old.drop(1))
        assertEquals(EpubParagraphPosition(5, 0.5f), remap.map(EpubParagraphPosition(3, 0.5f)))
        // Hai câu "Ừ." giống nhau vẫn theo đúng thứ tự.
        assertEquals(listOf(4, 6), listOf(2, 4).map { remap.map(EpubParagraphPosition(it, 0f)).index })
        assertEquals("epubpro:paragraph:8", remap.map("epubpro:paragraph:6"))
    }

    @Test
    fun `doan da sua thi ve dau doan tuong ung va khong vuot cuoi chuong`() {
        val remap = ParagraphRemap(old, listOf("Tên", "Thêm", "Một", "Ừ.", "Hai sửa"))
        assertEquals(EpubParagraphPosition(4, 0f), remap.map(EpubParagraphPosition(3, 0.7f)))
        assertEquals(EpubParagraphPosition(4, 0f), remap.map(EpubParagraphPosition(6, 0.7f)))
        assertEquals("cfi-la", remap.map("cfi-la"))
    }
}
