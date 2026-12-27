package com.epubpro.feature.reader.suggest

import com.epubpro.core.reader.filter.WholeParagraphFilter
import com.epubpro.core.storage.DismissedSuggestion
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule
import com.epubpro.domain.model.isJavaScriptCompatibleRegex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JunkLineFinderTest {

    /**
     * Quét các chương mẫu.
     *
     * @param chapters Đoạn của từng chương.
     * @param preferences Quy tắc đang có.
     * @param dismissed Gợi ý đã bỏ qua.
     * @return Gợi ý.
     */
    private fun scan(
        chapters: List<List<String>>,
        preferences: ContentFilterPreferences = ContentFilterPreferences(),
        dismissed: List<DismissedSuggestion> = emptyList()
    ): List<JunkSuggestion> {
        val finder = JunkLineFinder(preferences, dismissed)
        chapters.forEachIndexed { index, paragraphs -> finder.addChapter("Chương ${index + 1}", paragraphs) }
        return finder.suggestions()
    }

    /**
     * Cho biết quy tắc từ các gợi ý có xóa dòng này không.
     *
     * @param line Dòng cần xét.
     * @return `true` nếu bị xóa.
     */
    private fun List<JunkSuggestion>.removes(line: String): Boolean = WholeParagraphFilter.match(
        line,
        WholeParagraphFilter.compile(
            map { ContentFilterRule(pattern = it.pattern, isRegex = it.isRegex, isWholeParagraph = true) }
        )
    ) != null

    @Test
    fun catchesJunkWithoutSuggestingAnyStoryLine() {
        val chapterCount = 20
        val junk = JunkSamples.promo + JunkSamples.repeated + JunkSamples.subtle
        val story = (JunkSamples.story + JunkSamples.repeatedStory).distinct()
        val chapters = List(chapterCount) { chapter ->
            buildList {
                addAll(JunkSamples.story.filterIndexed { index, _ -> index % chapterCount == chapter })
                addAll(JunkSamples.promo.filterIndexed { index, _ -> index % chapterCount == chapter })
                if (chapter < 5) addAll(JunkSamples.repeated)
                if (chapter == 0) addAll(JunkSamples.subtle)
                if (chapter < 8) addAll(JunkSamples.repeatedStory)
            }
        }

        val suggestions = scan(chapters)
        val caught = junk.count { suggestions.removes(it) }
        val wrong = story.filter { suggestions.removes(it) }
        println("Bắt rác $caught/${junk.size} (${caught * 100 / junk.size}%), gợi ý nhầm ${wrong.size}/${story.size}")
        println("Bỏ sót: ${junk.filterNot { suggestions.removes(it) }}")

        assertTrue(junk.size >= 40 && story.size >= 80)
        assertEquals(emptyList<String>(), wrong)
        assertTrue(caught * 100 >= junk.size * 80)
    }

    @Test
    fun weakSignalAloneNeedsThreeChapters() {
        val line = "Nàng vẫn luôn ủng hộ tác giả ấy từ những ngày đầu."

        assertTrue(scan(List(2) { listOf(line) }).isEmpty())
        assertEquals(JunkKind.PROMO, scan(List(3) { listOf(line) }).single().kind)
    }

    @Test
    fun linesDifferingByNumberOrLinkBecomeOneNarrowRegex() {
        val suggestions = scan(
            listOf(
                listOf("Cầu đề cử! Đã có 15 phiếu (tuần 2).", "Đọc tại truyenmau.com/chuong-1 nhé."),
                listOf("Cầu đề cử! Đã có 230 phiếu (tuần 2).", "Đọc tại truyenmau.com/chuong-2 nhé.")
            )
        )

        assertEquals(2, suggestions.size)
        assertTrue(suggestions.all { it.isRegex && isJavaScriptCompatibleRegex(it.pattern) && it.chapterCount == 2 })
        assertTrue(suggestions.removes("Cầu đề cử! Đã có 7 phiếu (tuần 2)."))
        assertFalse(suggestions.removes("Cầu đề cử! Đã có 7 phiếu (tuần 3)."))
        assertFalse(suggestions.removes("Cầu đề cử! Đã có nhiều phiếu (tuần 2)."))
        assertTrue(suggestions.removes("Đọc tại truyenmau.com/chuong-99 nhé."))
        assertFalse(suggestions.removes("Đọc tại khac.com/chuong-1 nhé."))
        assertFalse(suggestions.removes("Đọc tại truyenmau.com/chuong-1 nhé. Hắn nói."))
    }

    @Test
    fun repeatedLinesWithoutSignalsAreNotGroupedByNumber() {
        val suggestions = scan(List(6) { listOf("Hắn lại nhận thêm được $it viên linh thạch hạ phẩm.") })

        assertEquals(emptyList<JunkSuggestion>(), suggestions)
    }

    @Test
    fun repeatedLineNeedsThreeChaptersAndFivePercent() {
        val line = JunkSamples.repeated.first()
        assertTrue(scan(List(2) { listOf(line) }).isEmpty())
        assertEquals(3, scan(List(3) { listOf(line) }).single().chapterCount)
        assertTrue(scan(List(100) { if (it < 4) listOf(line) else emptyList() }).isEmpty())
        assertEquals(JunkKind.REPEATED, scan(List(100) { if (it < 5) listOf(line) else emptyList() }).single().kind)
    }

    @Test
    fun skipsLinesAlreadyHandledOrDismissed() {
        val chapters = listOf(listOf("Cầu nguyệt phiếu!", "Nguồn: truyenmau.vn", "Converter: Mèo Lười"))
        val rules = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf(ContentFilterRule(pattern = "Cầu nguyệt phiếu!", isWholeParagraph = true))
        )

        val left = scan(chapters, rules, listOf(DismissedSuggestion("Converter: Mèo Lười", false)))

        assertEquals(listOf("Nguồn: truyenmau.vn"), left.map { it.example })
        assertEquals(3, scan(chapters, rules.copy(isFilterEnabled = false)).size)
    }

    @Test
    fun samplesLongBooksEvenly() {
        assertEquals(listOf(0, 1, 2), JunkLineFinder.sampleChapters(3))
        val sample = JunkLineFinder.sampleChapters(3000)
        assertEquals(JunkLineFinder.MAX_SCANNED_CHAPTERS, sample.distinct().size)
        assertEquals(0, sample.first())
        assertEquals(2999, sample.last())
    }

    @Test
    fun applyingWhileTheFilterIsOffKeepsOrPausesOldRules() {
        val old = ContentFilterPreferences(
            isFilterEnabled = false,
            rules = listOf(
                ContentFilterRule(id = "old", pattern = "hạc", replacement = "sếu"),
                ContentFilterRule(id = "off", pattern = "x", isEnabled = false),
                ContentFilterRule(id = "same", pattern = "cầu phiếu", isWholeParagraph = true, isEnabled = false)
            )
        )
        val chosen = listOf(
            JunkSuggestion("Cầu phiếu", false, "Cầu phiếu", 1, 1, JunkKind.PROMO),
            JunkSuggestion("""Phiếu \d+""", true, "Phiếu 1", 1, 1, JunkKind.PROMO)
        )
        assertEquals(1, old.rulesRevivedByEnabling(isSpeech = false))

        val kept = old.withJunkRules(chosen, keepOldRules = true)
        val paused = old.withJunkRules(chosen, keepOldRules = false)

        assertTrue(kept.isFilterEnabled && paused.isFilterEnabled)
        assertEquals(4, kept.rules.size)
        assertEquals(listOf(true, false, true, true), kept.rules.map { it.isEnabled })
        assertEquals(listOf(false, false, true, true), paused.rules.map { it.isEnabled })
        assertTrue(paused.rules.last().isWholeParagraph && paused.rules.last().isRegex)
        assertEquals(0, paused.rulesRevivedByEnabling(isSpeech = false))
    }
}
