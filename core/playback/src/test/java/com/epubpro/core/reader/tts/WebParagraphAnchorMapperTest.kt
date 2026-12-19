package com.epubpro.core.reader.tts

import com.epubpro.domain.model.ReadingParagraphAnchor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Kiểm thử ánh xạ đoạn EPUB/TTS ↔ `paragraph_index` web theo cách server tách chữ từ EPUB.
 */
class WebParagraphAnchorMapperTest {

    /** EPUB do server xuất: tiêu đề h1 và mỗi dòng một thẻ p, hai cách đếm trùng nhau. */
    @Test
    fun exportedChapterMapsOneToOne() {
        val html = "<html><body><h1>Chương 2</h1><p>Đoạn một.</p><p>Đoạn <i>hai</i>.</p><p>***</p></body></html>"

        val map = WebParagraphAnchorMapper.build(html)

        assertEquals(4, map.webParagraphCount)
        assertEquals(ReadingParagraphAnchor.START, map.toWebAnchor(0))
        assertEquals(ReadingParagraphAnchor(2, 0f), map.toWebAnchor(2))
        assertEquals(3, map.toTtsParagraphIndex(ReadingParagraphAnchor(3, 0.5f)))
        assertEquals(paragraphCount(html), 4)
    }

    /** `<br>` tách đoạn phía server nhưng không tách đoạn TTS; đoạn emoji bị web bỏ khỏi bộ đếm. */
    @Test
    fun brSplitsWebParagraphsAndEmojiBlocksAreSkipped() {
        val html = "<body><h2>Chương 5</h2><p>Dòng a<br/>dòng b<br/>dòng c</p><p>🌸</p><div>Kết thúc</div></body>"

        val map = WebParagraphAnchorMapper.build(html)

        // Web: [Chương 5, Dòng a, dòng b, dòng c, Kết thúc]; TTS: [Chương 5, Dòng a dòng b dòng c, 🌸?, Kết thúc]
        assertEquals(5, map.webParagraphCount)
        assertEquals(ReadingParagraphAnchor(1, 0f), map.toWebAnchor(1))
        assertEquals(1, map.toTtsParagraphIndex(ReadingParagraphAnchor(2, 0.3f)))
        assertEquals(1, map.toTtsParagraphIndex(ReadingParagraphAnchor(3, 0f)))
        val lastTts = paragraphCount(html) - 1
        assertEquals(ReadingParagraphAnchor(4, 0f), map.toWebAnchor(lastTts))
        assertEquals(lastTts, map.toTtsParagraphIndex(ReadingParagraphAnchor(4, 0f)))
    }

    /** Mốc vượt số đoạn (chương bị rút ngắn) về đoạn cuối; chương rỗng không có mốc. */
    @Test
    fun outOfRangeAnchorGoesToLastParagraphAndEmptyChapterHasNone() {
        val map = WebParagraphAnchorMapper.build("<body><p>Một</p><p>Hai</p></body>")
        assertEquals(1, map.toTtsParagraphIndex(ReadingParagraphAnchor(40, 0.2f)))

        val empty = WebParagraphAnchorMapper.build("<body>   </body>")
        assertNull(empty.toWebAnchor(0))
        assertNull(empty.toTtsParagraphIndex(ReadingParagraphAnchor.START))
    }

    /** Đoạn chỉ 1 ký tự bị TTS bỏ nhưng web vẫn đếm: chỉ số TTS vẫn trỏ đúng đoạn web. */
    @Test
    fun singleCharacterParagraphSkippedByTtsKeepsMappingAligned() {
        val html = "<body><p>Mở đầu</p><p>*</p><p>Tiếp theo</p></body>"

        val map = WebParagraphAnchorMapper.build(html)

        assertEquals(3, map.webParagraphCount)
        assertEquals(ReadingParagraphAnchor(2, 0f), map.toWebAnchor(1))
        assertEquals(1, map.toTtsParagraphIndex(ReadingParagraphAnchor(1, 0f)))
    }

    /** Đoạn EPUB chứa nhiều đoạn web (`<br>`): phần đoạn quy đổi theo độ dài chữ của từng đoạn web. */
    @Test
    fun fractionInsideEpubParagraphMapsToWebOffsetAndBack() {
        // Đoạn TTS 1 = "aaaa" (4) + "bbbbbbbbbbbb" (12): tổng 16 ký tự
        val html = "<body><p>Mở đầu</p><p>aaaa<br/>bbbbbbbbbbbb</p><p>Kết</p></body>"

        val map = WebParagraphAnchorMapper.build(html)

        assertEquals(ReadingParagraphAnchor(1, 0f), map.toWebAnchor(1, 0f))
        assertEquals(ReadingParagraphAnchor(1, 0.5f), map.toWebAnchor(1, 2f / 16f))
        assertEquals(ReadingParagraphAnchor(2, 0.5f), map.toWebAnchor(1, 10f / 16f))
        assertEquals(ReadingParagraphAnchor(2, 1f), map.toWebAnchor(1, 1f))

        assertEquals(EpubParagraphPosition(1, 2f / 16f), map.toEpubPosition(ReadingParagraphAnchor(1, 0.5f)))
        assertEquals(EpubParagraphPosition(1, 10f / 16f), map.toEpubPosition(ReadingParagraphAnchor(2, 0.5f)))
        assertEquals(EpubParagraphPosition(2, 0.25f), map.toEpubPosition(ReadingParagraphAnchor(3, 0.25f)))
        // Mốc vượt số đoạn: cuối đoạn cuối cùng
        assertEquals(EpubParagraphPosition(2, 1f), map.toEpubPosition(ReadingParagraphAnchor(9, 0f)))
    }

    private fun paragraphCount(html: String): Int =
        TtsTextParser.parseHtmlToChunks(html).maxOf { it.paragraphIndex } + 1
}
