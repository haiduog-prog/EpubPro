package com.epubpro.core.reader.filter

import org.junit.Assert.assertEquals
import org.junit.Test

/** Kiểm thử chữ đưa cho máy đọc. */
class SpokenTextCleanerTest {

    /**
     * So chữ sau khi dọn với kỳ vọng.
     *
     * @param expected Chữ mong đợi.
     * @param text Chữ gốc.
     */
    private fun assertSpoken(expected: String, text: String) = assertEquals(expected, SpokenTextCleaner.clean(text))

    @Test
    fun linesWithNothingToHearAreSkipped() {
        listOf("***", "* * *", "———", "=====", "◆◇◆", "……", "?!", "☆☆☆", "\u200B", "😀👍🏽", "https://truyen.example/a?b=1")
            .forEach { assertSpoken("", it) }
    }

    @Test
    fun decorationInsideASentenceIsDropped() {
        assertSpoken("Được nha", "Được nha~ ❤️")
        assertSpoken("Đấu Phá Thương Khung là truyện", "《Đấu Phá Thương Khung》 là truyện")
        assertSpoken("Hệ thống, Chào ký chủ!", "【Hệ thống】Chào ký chủ!!!")
        assertSpoken("Đi thôi. Hắn nói", "「Đi thôi.」 Hắn nói")
        assertSpoken("Cái gì? Ta — không... biết…", "Cái gì!?!? Ta——không...... biết………")
        assertSpoken("Đọc tại nhé", "Đọc tại www.truyen.example/abc nhé")
        assertSpoken("nghe", "ng\u00ADhe")
    }

    @Test
    fun textThatCarriesMeaningIsKept() {
        listOf(
            "Nước sôi ở 100°C, giá 5% + 3 = 8.",
            "- Anh đi đâu? - cô hỏi...",
            "[cười] C++ và C# (số 1/2)",
            "Lý Tiểu Long, 1940–1973",
            "第一章 開始"
        ).forEach { assertSpoken(it, it) }
        assertSpoken("Nghỉ 3-5 ngày", "Nghỉ 3 ~ 5 ngày")
    }
}
