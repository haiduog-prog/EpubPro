package com.epubpro.feature.reader.webview

import com.epubpro.domain.model.Highlight
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReaderTextSelectionTest {

    /** Vùng chọn trang báo về được đọc đủ chữ và hai đầu. */
    @Test
    fun selectionIsReadFromPageJson() {
        val selection = ReaderTextSelection.fromJson(
            """{"text":" Câu \"hai\"\n\nĐoạn sau ","startParagraph":3,"startFraction":0.25,"endParagraph":4,"endFraction":0.5}"""
        )

        assertEquals("Câu \"hai\"\nĐoạn sau", selection?.text)
        assertEquals(ReaderTextPosition(3, 0.25f), selection?.start)
        assertEquals(ReaderTextPosition(4, 0.5f), selection?.end)
    }

    /** Không chọn gì, hoặc trang không định vị được, thì không có vùng chọn. */
    @Test
    fun unusableSelectionIsNull() {
        assertNull(ReaderTextSelection.fromJson(""))
        assertNull(ReaderTextSelection.fromJson("{}"))
        assertNull(
            ReaderTextSelection.fromJson(
                """{"text":"  ","startParagraph":0,"startFraction":0,"endParagraph":0,"endFraction":1}"""
            )
        )
    }

    /** Locator lưu xuống đọc lại đúng điểm cũ, kể cả phần đoạn rất nhỏ. */
    @Test
    fun locatorRoundTrips() {
        listOf(ReaderTextPosition(0, 0f), ReaderTextPosition(12, 0.4615f), ReaderTextPosition(7, 0.00001f)).forEach {
            assertEquals(it, ReaderTextPosition.fromLocator(it.toLocator()))
        }
        assertEquals(ReaderTextPosition(5, 0f), ReaderTextPosition.fromLocator("epubpro:paragraph:5"))
    }

    /** Locator sai dạng không được hiểu thành đầu chương. */
    @Test
    fun malformedLocatorIsNull() {
        listOf("", "epubcfi(/6/4)", "epubpro:paragraph:x", "epubpro:paragraph:-1", "epubpro:paragraph:2@9", "epubpro:paragraph:2@NaN")
            .forEach { assertNull(it, ReaderTextPosition.fromLocator(it)) }
    }

    /** Đoạn đã tô có vị trí hỏng bị bỏ qua, các đoạn còn lại vẫn được gửi cho trang. */
    @Test
    fun highlightsWithBrokenLocatorAreSkipped() {
        val json = JSONArray(
            listOf(
                highlight("a", start = "epubpro:paragraph:2@0.5", end = "epubpro:paragraph:3@0.1"),
                highlight("b", start = "hỏng", end = "hỏng")
            ).toHighlightsJson()
        )

        assertEquals(1, json.length())
        val item = json.getJSONObject(0)
        assertEquals("a", item.getString("id"))
        assertEquals(2, item.getInt("startParagraph"))
        assertEquals(0.5, item.getDouble("startFraction"), 1e-6)
        assertEquals(3, item.getInt("endParagraph"))
    }

    /**
     * Tạo một đoạn đã tô để thử.
     *
     * @param id ID đoạn.
     * @param start Locator đầu đoạn.
     * @param end Locator cuối đoạn.
     * @return Đoạn đã tô với nội dung mẫu.
     */
    private fun highlight(id: String, start: String, end: String) = Highlight(
        id = id,
        bookId = "book",
        chapterIndex = 0,
        startCfi = start,
        endCfi = end,
        selectedText = "chữ",
        colorHex = "#FFEB3B",
        note = null,
        createdAt = 0L
    )
}
