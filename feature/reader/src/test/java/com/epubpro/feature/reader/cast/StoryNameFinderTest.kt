package com.epubpro.feature.reader.cast

import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.model.TtsPlayerState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** Kiểm tra gợi ý tên nhân vật và mốc chặn lộ truyện. Mọi câu mẫu là câu tự viết. */
class StoryNameFinderTest {

    private fun names(vararg paragraphs: String) = StoryNameFinder.find(paragraphs.map { listOf(it) }).map { it.name }

    @Test
    fun `speakers come first, then the most mentioned`() {
        assertEquals(
            listOf("Lâm Phong", "Klein", "Tô Nhi"),
            names(
                "Lâm Phong nói: “Đi thôi.”",
                "“Được.” Lâm Phong gật đầu, đáp.",
                "Klein khẽ cười nói: “Tất nhiên.”",
                "Mọi ánh mắt đổ về phía Klein.",
                "Hắn nhìn Tô Nhi. Bên cạnh Tô Nhi là một con mèo, mèo của Tô Nhi."
            )
        )
    }

    @Test
    fun `places, factions, titles and sentence starters are not names`() {
        assertEquals(
            emptyList<String>(),
            names(
                "Hắn rời Thanh Vân Tông, qua Hắc Phong Sơn rồi vào Lạc Dương Thành.",
                "Thanh Vân Tông, Hắc Phong Sơn, Lạc Dương Thành đều ở phía đông.",
                "Đệ tử Thanh Vân Tông nhìn Hắc Phong Sơn và Lạc Dương Thành.",
                "Trưởng Lão nói: “Không được.” Sư Phụ cũng nói: “Phải.”",
                "Trời đã sáng. Trời lại tối. Trời đổ mưa. Trời quang.",
                "Chương Năm, Chương Năm, Chương Năm."
            )
        )
    }

    @Test
    fun `kinds of beings are not names`() {
        assertEquals(
            setOf("Lâm Phong", "Trần Bình"),
            names(
                "Hồ tộc nói: “Lui.” Hắn sợ Hồ tộc, càng sợ cả Hồ tộc trên núi.",
                "Một con Thực nhân ma nói: “Đói.” Thêm Thực nhân ma, lại Thực nhân ma.",
                "Hắn nấp sau Tượng đá, dưới Tượng đá, bên Tượng đá.",
                "Lâm Phong nhân tiện hỏi: “Đi không?”",
                "Trần Bình thú nhận. Trần Bình tinh nghịch nói: “Ta.”"
            ).toSet()
        )
    }

    @Test
    fun `leading common words are cut off`() {
        assertEquals(listOf("Vương Lâm"), names("Nhưng Vương Lâm nói: “Chưa đủ.”"))
    }

    @Test
    fun `names starting with an everyday word keep that word`() {
        assertEquals(listOf("Thanh Vân"), names("Thanh Vân nói: “Đi.”"))
        assertEquals(listOf("Từ Phượng Niên"), names("Nhưng Từ Phượng Niên nói: “Đi.”"))
        assertEquals(listOf("Thanh"), names("Hắn nhìn Thanh. Rồi Thanh nói: “Đi.”"))
        // "Từ" ở đây là giới từ: Lâm Phong đứng riêng ở câu khác.
        assertEquals(
            listOf("Lâm Phong"),
            names("Từ Lâm Phong nói một câu, ai cũng im.", "Hắn nhìn Lâm Phong.", "Rồi Lâm Phong nói: “Đi.”")
        )
        assertEquals(listOf("Thanh Vân", "Vân"), names("Thanh Vân nói: “Đi.” Hắn nhìn Thanh Vân.", "Rồi Vân nói: “Ừ.”"))
    }

    @Test
    fun `nothing after the mark is scanned`() = runBlocking {
        val loaded = ArrayList<Int>()
        val chapter = listOf(
            TtsChunk(0, 0, "Lâm Phong nói: “Đi.”"),
            TtsChunk(1, 1, "Tô Nhi đáp: “Được.”")
        )

        val paragraphs = CastNameSource.paragraphsBefore(StoryMark(chapterIndex = 70, paragraphIndex = 1, fraction = 0f)) {
            loaded += it
            chapter
        }

        assertEquals((11..70).toList(), loaded)
        assertEquals(59 * 2 + 1, paragraphs.size)
        assertEquals(listOf(chapter[0].text), paragraphs.last())
        val early = CastNameSource.paragraphsBefore(StoryMark(0, 1, 0f)) { chapter }
        assertEquals(listOf("Lâm Phong"), StoryNameFinder.find(early).map { it.name })
    }

    @Test
    fun `mark follows the sentence being heard of this book only`() {
        val page = StoryMark(3, 4, 0.5f)
        val state = TtsPlayerState.Paused(
            bookId = "a",
            chapterIndex = 1,
            currentChunkIndex = 0,
            totalChunks = 1,
            currentChunk = TtsChunk(0, 9, "x", startFraction = 0.25f)
        )

        assertEquals(StoryMark(1, 9, 0.25f), CastNameSource.mark(state, "a", page))
        assertEquals(page, CastNameSource.mark(state, "b", page))
        assertEquals(page, CastNameSource.mark(TtsPlayerState.Idle, "a", page))
    }
}
