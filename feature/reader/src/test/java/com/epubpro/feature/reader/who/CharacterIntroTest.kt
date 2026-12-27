package com.epubpro.feature.reader.who

import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule
import com.epubpro.domain.model.IndexedChapter
import com.epubpro.domain.model.TtsChunk
import com.epubpro.feature.reader.webview.ReaderTextPosition
import java.text.Normalizer
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm thử khớp tên, chọn câu giới thiệu và việc không lộ phần chưa đọc. */
class CharacterIntroTest {

    private val rules = ContentFilterPreferences(isFilterEnabled = false)
    private val klein = StoryNameMatcher.from("Klein")!!

    /**
     * @param texts Các câu, mỗi câu một đoạn.
     * @return Câu của một chương.
     */
    private fun sentences(vararg texts: String) =
        texts.mapIndexed { index, text -> TtsChunk(id = index, paragraphIndex = index, text = text) }

    /**
     * Kết quả một lần tra, kèm các chương đã bị nạp.
     *
     * @property intro Phần giới thiệu.
     * @property loaded Vị trí chương đã nạp theo thứ tự.
     */
    private class Lookup(val intro: CharacterIntro?, val loaded: List<Int>)

    /**
     * Chạy bộ tìm với sách giả.
     *
     * @param mode Bản đang đọc.
     * @param shown Câu của từng chương ở bản đang đọc.
     * @param current Chương đang đọc.
     * @param mark Mốc trong chương đang đọc.
     * @param indexed Chữ chỉ mục theo chương.
     * @param displayRules Bộ lọc hiển thị.
     * @param broken Các chương nạp bị lỗi.
     * @return Kết quả và các chương đã nạp.
     */
    private fun lookUp(
        mode: CharacterSearchMode,
        shown: List<List<TtsChunk>>,
        current: Int,
        mark: ReaderTextPosition = ReaderTextPosition(100, 0f),
        indexed: List<String> = shown.map { chapter -> chapter.joinToString(" ") { it.text } },
        displayRules: ContentFilterPreferences = rules,
        broken: Set<Int> = emptySet()
    ): Lookup {
        val loaded = ArrayList<Int>()
        val finder = CharacterIntroFinder(
            chapterTitle = { "Chương ${it + 1}" },
            loadSentences = {
                loaded += it
                check(it !in broken) { "Chương hỏng" }
                shown[it]
            },
            indexedChapters = { range ->
                indexed.mapIndexed { index, text -> IndexedChapter(index, "", text) }.asFlow().filter { it.index in range }
            }
        )
        val intro = runBlocking {
            finder.find(StoryNameMatcher.from("Klein")!!, mode, current, shown[current], mark, displayRules)
        }
        return Lookup(intro, loaded)
    }

    @Test
    fun `matches whole names case sensitively`() {
        assertTrue(klein.isIn("Hắn gọi: “Klein!”"))
        assertFalse(klein.isIn("Kleinert đứng đó."))
        assertEquals("Klein", StoryNameMatcher.from(" “Klein,” ")!!.name)
        assertTrue(StoryNameMatcher.from("Lâm Phong.")!!.isIn("Rồi Lâm\u00A0 Phong đi mất."))
        assertFalse(StoryNameMatcher.from("Vân")!!.isIn("Mấy đám vân trắng."))
        assertFalse(StoryNameMatcher.from("Lâm")!!.isIn("Lâmm bước vào."))
        val decomposed = Normalizer.normalize("Lâm", Normalizer.Form.NFD)
        assertTrue(StoryNameMatcher.from(decomposed)!!.isIn("Lâm bước vào."))
        assertTrue(StoryNameMatcher.from("Lâm")!!.isIn("$decomposed bước vào."))
        assertTrue(StoryNameMatcher.from("林风")!!.isIn("少年林风走了。"))
    }

    @Test
    fun `rejects selections that are not a name`() {
        assertNull(StoryNameMatcher.from("123 …"))
        assertNull(StoryNameMatcher.from("Klein\nAudrey"))
        assertNull(StoryNameMatcher.from("a".repeat(41)))
    }

    @Test
    fun `keeps the first mention and skips headings dialogue and repeats`() {
        val first = "“Klein đâu rồi?”"
        val intro = "Klein là con trai út của một gia đình thợ đồng hồ ở phố cổ."
        val repeat = "Klein là con trai út của một gia đình thợ đồng hồ ở khu phố cổ."
        val spoken = "“Klein là kẻ nói dối, ai ở phố này cũng biết điều đó rồi.”"
        val last = "Klein khép cửa."
        val chapter = IntroChapter(0, "Klein", sentences("Klein", first, intro, repeat, spoken, last))

        val result = CharacterIntroBuilder.build(klein, listOf(chapter), null, 1)!!

        assertEquals(listOf(first, intro, last), result.quotes.map { it.text })
        assertNull(result.latest)
        assertEquals(1, result.quotes.first().paragraphIndex)
    }

    @Test
    fun `never quotes the current chapter from the mark onwards`() {
        val before = "Klein là người gác đêm mới của thị trấn ven sông này."
        val atMark = "Klein bất ngờ phản bội cả nhóm ngay trong đêm hôm đó."
        val after = "Klein bỏ trốn khỏi thị trấn trước khi trời kịp sáng."
        val current = sentences(before, atMark, after)

        CharacterSearchMode.entries.forEach { mode ->
            val intro = lookUp(mode, listOf(current), 0, ReaderTextPosition(1, 0f)).intro!!
            assertEquals(listOf(before), intro.quotes.map { it.text })
            assertNull(intro.latest)

            // Tên chỉ có từ mốc trở đi và ở chương sau thì coi như chưa gặp.
            val unseen = lookUp(
                mode,
                listOf(sentences("Trời mưa suốt đêm."), sentences("Ở bến đò.", atMark), sentences(after)),
                current = 1,
                mark = ReaderTextPosition(1, 0f)
            )
            assertNull(unseen.intro)
            assertTrue(unseen.loaded.all { it < 1 })
        }
    }

    @Test
    fun `original version counts chapters and finds the latest one`() {
        val shown = List(8) { sentences("Klein làm việc thứ $it ở xưởng.") }
        val lookup = lookUp(CharacterSearchMode.ORIGINAL, shown, current = 6, mark = ReaderTextPosition(0, 0f))

        assertEquals(6, lookup.intro!!.chapterCount)
        assertEquals(5, lookup.intro.latest!!.chapterIndex)
        assertEquals(listOf(0, 1, 2, 5), lookup.loaded)
    }

    @Test
    fun `a rule that eats the one line index does not hide the chapter`() {
        val filter = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf(ContentFilterRule(pattern = "Nguồn:.*", isRegex = true))
        )
        val shown = listOf(sentences("Klein mở cửa."), sentences("Đoạn đang đọc."))
        val lookup = lookUp(
            CharacterSearchMode.ORIGINAL, shown, current = 1,
            indexed = listOf("Nguồn: abc.com Klein mở cửa.", "Đoạn đang đọc."), displayRules = filter
        )

        assertEquals(0, lookup.intro!!.quotes.single().chapterIndex)
    }

    @Test
    fun `skips broken chapters but never claims a first sighting because of them`() {
        val shown = listOf(sentences("Mưa."), sentences("Klein mở cửa."), sentences("Đoạn đang đọc."))
        val found = lookUp(CharacterSearchMode.CONVERTED, shown, current = 2, broken = setOf(0))
        assertEquals(1, found.intro!!.quotes.single().chapterIndex)

        assertThrows(IllegalStateException::class.java) {
            lookUp(CharacterSearchMode.CONVERTED, shown, current = 2, broken = setOf(1))
        }
    }

    @Test
    fun `ai version moves on when the shown chapter lost the name`() {
        val indexed = List(4) { "Klein ở đây." }
        val shown = listOf(
            sentences("Clai là tên mà bản viết lại dùng."),
            sentences("Klein vốn là thư ký của toà soạn báo cũ."),
            sentences("Mưa rơi."),
            sentences("Đoạn đang đọc.")
        )
        val lookup = lookUp(CharacterSearchMode.AI, shown, current = 3, indexed = indexed)

        assertEquals(1, lookup.intro!!.quotes.single().chapterIndex)
        assertNull(lookup.intro.chapterCount)
        assertTrue(lookup.loaded.all { it < 3 })
    }

    @Test
    fun `converted version stops early and then reads backwards`() {
        val shown = List(20) { index ->
            if (index in listOf(1, 2, 3, 15)) sentences("Klein xuất hiện lần $index trong truyện.")
            else sentences("Không có ai ở đây.")
        }
        val lookup = lookUp(CharacterSearchMode.CONVERTED, shown, current = 18, indexed = emptyList())

        assertNotNull(lookup.intro)
        assertEquals(15, lookup.intro!!.latest!!.chapterIndex)
        assertNull(lookup.intro.chapterCount)
        assertEquals(listOf(0, 1, 2, 3, 17, 16, 15), lookup.loaded)
    }
}
