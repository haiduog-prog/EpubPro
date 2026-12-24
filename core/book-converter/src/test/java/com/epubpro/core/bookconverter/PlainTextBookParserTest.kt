package com.epubpro.core.bookconverter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm tra tách chương, ghép đoạn và đoán tên sách của file `.txt`. */
class PlainTextBookParserTest {

    private val labels = PlainTextLabels(
        part = { "Phần $it" },
        chapterPart = { title, index, total -> "$title ($index/$total)" }
    )
    private val prose = "Tiêu Viêm nhìn lên bầu trời, khẽ thở dài một tiếng rồi quay người bước đi."

    @Test
    fun splitsVietnameseChaptersAndReadsMetadata() {
        val book = parse(
            """
            Tên truyện: Đấu Phá Thương Khung
            Tác giả: Thiên Tàm Thổ Đậu
            Nguồn: sưu tầm
            ==========
            Chương 1: Thiên tài rơi rụng
            $prose
            - Chương 3 đã có chưa? - hắn hỏi.

            Chương 2 Đấu khí đại lục
            $prose
            CHƯƠNG 3
            Khách tới

            $prose
            $prose
            """,
            "dpt.txt"
        )

        assertEquals("Đấu Phá Thương Khung", book.title)
        assertEquals("Thiên Tàm Thổ Đậu", book.author)
        assertEquals("vi", book.language)
        assertEquals(
            listOf("Đấu Phá Thương Khung", "Chương 1: Thiên tài rơi rụng", "Chương 2 Đấu khí đại lục", "CHƯƠNG 3: Khách tới"),
            book.chapters.map { it.title }
        )
        assertEquals(listOf("Nguồn: sưu tầm"), book.chapters[0].paragraphs)
        assertEquals(listOf(prose, "- Chương 3 đã có chưa? - hắn hỏi."), book.chapters[1].paragraphs)
        assertEquals(listOf(prose, prose), book.chapters[3].paragraphs)
    }

    @Test
    fun recognisesOtherHeadingStyles() {
        val styles = listOf(
            "Đệ nhất chương Thiên tài", "Đệ 2 chương: Đấu khí", "Quyển 1 - Chương 3: Khách", "=== Chương 004 ===",
            "Chương Một: Mở màn", "Chương XII. Trở về", "Chapter 7 - Home", "【Chương 8】", "Chương 9.5: Phụ", "Chương cuối: Kết",
            "第十章 归来", "第一卷 初始 第11章 相遇", "Ngoại truyện 1: Năm ấy", "Lời tựa"
        )

        val book = parse(styles.joinToString("\n") { "$it\n$prose\n$prose" }, "a.txt")

        assertEquals(styles.size, book.chapters.size)
        assertEquals("Chương 004", book.chapters[3].title)
        assertEquals("Chương 8", book.chapters[7].title)
    }

    @Test
    fun ordinarySentencesAreNotHeadings() {
        val sentences = listOf(
            "Chương 5 này viết dở quá, hắn nghĩ.", "Chương vi phạm quy định đã bị gỡ", "Phần 2 người còn lại đi theo",
            "Hồi 5 tuổi, hắn đã biết đọc.", "chương 7 có vẻ hay", "Tập 3 cuốn sách lại với nhau", "Kết thúc.", "Mở đầu câu chuyện là một ngày mưa"
        )

        val book = parse("Chương 1: Đầu\n$prose\n${sentences.joinToString("\n")}\nChương 2: Sau\n$prose", "a.txt")

        assertEquals(listOf("Chương 1: Đầu", "Chương 2: Sau"), book.chapters.map { it.title })
        assertEquals(listOf(prose) + sentences, book.chapters[0].paragraphs)
    }

    @Test
    fun dropsTableOfContentsAndRepeatedTitlesButKeepsVolumeNames() {
        val book = parse(
            """
            Mục lục
            Chương 1: Đầu
            Chương 2: Sau

            Quyển 1: Thiếu niên
            Chương 1: Đầu
            Chương 1 - Đầu
            $prose
            Chương 2: Sau
            $prose
            Quyển 2: Trưởng thành
            """,
            "a.txt"
        )

        assertEquals(listOf("Chương 1 - Đầu", "Chương 2: Sau"), book.chapters.map { it.title })
        assertEquals(listOf("Quyển 1: Thiếu niên", prose), book.chapters[0].paragraphs)
        assertEquals(listOf(prose, "Quyển 2: Trưởng thành"), book.chapters[1].paragraphs)
    }

    @Test
    fun partsInsideChaptersAreNotSplitButPartsAloneAre() {
        val nested = parse("Chương 1\n$prose\nPhần 1:\n$prose\nChương 2\n$prose\nPhần 2:\n$prose", "a.txt")
        val alone = parse("Phần 1: Đi\n$prose\nPhần 2: Về\n$prose", "a.txt")

        assertEquals(listOf("Chương 1", "Chương 2"), nested.chapters.map { it.title })
        assertEquals(listOf("Phần 1: Đi", "Phần 2: Về"), alone.chapters.map { it.title })
    }

    @Test
    fun acceptsNumberedChaptersOnlyWhenTheyHaveContent() {
        val body = List(8) { prose }.joinToString("\n")
        val chapters = parse("1. Đi\n$body\n2. Về\n$body\n5\n$body\n3\n$body", "a.txt")
        val list = parse("Cần mua:\n1. Gạo\n2. Muối\n3. Mắm\n$prose", "a.txt")

        assertEquals(listOf("1. Đi", "2. Về", "3"), chapters.chapters.map { it.title })
        assertEquals(1, list.chapters.size)
        assertEquals(5, list.chapters.single().paragraphs.size)
    }

    @Test
    fun joinsHardWrappedLines() {
        val paragraph = listOf(
            "Tiêu Viêm nhìn lên bầu trời, khẽ thở dài một tiếng rồi quay người bước",
            "đi, để lại phía sau tiếng gió thổi qua rặng cây già đứng bên cạnh con",
            "Chương 3 của cuốn sách cũ mà hắn vẫn mang theo bên mình suốt bao năm",
            "tháng dài đằng đẵng ấy."
        )
        val text = "Chương 1\n\n" + List(12) { paragraph.joinToString("\n") }.joinToString("\n\n") + "\n\nChương 2\n\n" +
            paragraph.joinToString("\n") + "\n- Đi thôi! - có người gọi hắn từ phía xa vọng lại trong gió\nlạnh."

        val book = parse(text, "a.txt")

        assertEquals(listOf("Chương 1", "Chương 2"), book.chapters.map { it.title })
        assertEquals(List(12) { paragraph.joinToString(" ") }, book.chapters[0].paragraphs)
        assertEquals("- Đi thôi! - có người gọi hắn từ phía xa vọng lại trong gió lạnh.", book.chapters[1].paragraphs.last())
    }

    @Test
    fun textWithoutHeadingsIsSplitIntoParts() {
        val short = parse(List(10) { prose }.joinToString("\n"), "Truyện_ngắn_hay.TXT")
        val long = parse(List(1000) { prose }.joinToString("\n"), "a.txt")

        assertEquals("Truyện ngắn hay", short.chapters.single().title)
        assertEquals(listOf("Phần 1", "Phần 2", "Phần 3", "Phần 4"), long.chapters.map { it.title })
        assertEquals(1000, long.chapters.sumOf { it.paragraphs.size })
    }

    @Test
    fun hugeChaptersAndParagraphsAreDivided() {
        val book = parse("Chương 1: Dài\n" + List(4000) { prose }.joinToString(" ") + "\nChương 2: Ngắn\n$prose", "a.txt")

        val parts = book.chapters.dropLast(1)
        assertEquals("Chương 1: Dài (1/${parts.size})", parts.first().title)
        assertTrue(parts.all { chapter -> chapter.paragraphs.all { it.length <= 6000 && it.endsWith('.') } })
        assertEquals(List(4000) { prose }.joinToString(" "), parts.flatMap { it.paragraphs }.joinToString(" "))
        assertEquals("Chương 2: Ngắn", book.chapters.last().title)
    }

    @Test
    fun fileNameBecomesTheTitle() {
        assertEquals("dau pha thuong khung", parse(prose, "dau-pha-thuong-khung.txt").title)
        assertEquals("[Dịch] Ma Thú - Full", parse(prose, "[Dịch] Ma Thú - Full.txt").title)
        assertEquals("斗破苍穹", parse(prose, "《斗破苍穹》作者：天蚕土豆.txt").title)
    }

    @Test
    fun emptyTextIsRejected() {
        assertThrows(BookConversionException::class.java) { parse(" \n\n=====\n", "a.txt") }
    }

    @Test
    fun aVeryLongNovelIsParsedQuickly() {
        val text = (1..5000).joinToString("\n") { "Chương $it: Tên chương $it\n" + List(60) { prose }.joinToString("\n") }
        val lines = text.lines()

        val started = System.nanoTime()
        val book = PlainTextBookParser.parse(lines, "a.txt", labels)
        val millis = (System.nanoTime() - started) / 1_000_000

        assertEquals(5000, book.chapters.size)
        assertTrue("Tách 5.000 chương mất $millis ms", millis < 10_000)
    }

    /**
     * Tách sách từ văn bản, bỏ thụt lề do cách viết test.
     *
     * @param text Nội dung file.
     * @param fileName Tên file.
     * @return Sách đã tách.
     */
    private fun parse(text: String, fileName: String): PlainTextBook =
        PlainTextBookParser.parse(text.trimIndent().lines(), fileName, labels)
}
