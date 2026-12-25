package com.epubpro.feature.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm thử ước lượng thời gian đọc hết chương. */
class ReadingPaceTest {
    private fun page(number: Int, chapter: Int = 0, isListening: Boolean = false) =
        ReadingPage(chapterIndex = chapter, page = number, totalPages = 10, isListening = isListening)

    @Test
    fun `learns from steady page turns`() {
        val tracker = ReadingPaceTracker(1_000f)
        assertEquals(10, tracker.minutesLeft(page(1), 10_000))
        assertEquals(1, tracker.minutesLeft(page(10), 10_000))

        // Mỗi trang 1000 ký tự đọc trong 2 phút: tốc độ tiến dần về 500.
        var now = 0L
        tracker.onPage(page(1), 10_000, now)
        (2..10).forEach { now += 120_000L; assertTrue(tracker.onPage(page(it), 10_000, now)) }
        assertTrue(tracker.charactersPerMinute in 500f..650f)
    }

    @Test
    fun `ignores turns that are not reading`() {
        val tracker = ReadingPaceTracker(1_000f)
        tracker.onPage(page(1), 10_000, 0L)
        assertFalse("lướt nhanh", tracker.onPage(page(2), 10_000, 2_000L))
        assertFalse("để máy đó", tracker.onPage(page(3), 10_000, 3_600_000L))
        assertFalse("nhảy trang", tracker.onPage(page(7), 10_000, 3_660_000L))
        assertFalse("lật lùi", tracker.onPage(page(6), 10_000, 3_720_000L))
        assertFalse("sang chương", tracker.onPage(page(7, chapter = 1), 10_000, 3_780_000L))
        assertFalse("đang nghe", tracker.onPage(page(8, chapter = 1, isListening = true), 10_000, 3_840_000L))
        tracker.onPage(page(1), 10_000, 4_000_000L)
        tracker.leave()
        assertFalse("vừa quay lại app", tracker.onPage(page(2), 10_000, 4_060_000L))
        assertEquals(1_000f, tracker.charactersPerMinute, 0f)
    }

    @Test
    fun `hides the estimate when it would be wrong`() {
        val tracker = ReadingPaceTracker(Float.NaN)
        assertEquals(1_100f, tracker.charactersPerMinute, 0f)
        assertNull(tracker.minutesLeft(page(1).copy(totalPages = UNKNOWN_TOTAL_PAGES), 10_000))
        assertNull(tracker.minutesLeft(page(1), 0))
        assertNull(tracker.minutesLeft(page(1, isListening = true), 10_000))
    }

    @Test
    fun `auto scroll drives the estimate without teaching the pace`() {
        val tracker = ReadingPaceTracker(1_000f)
        val auto = { number: Int -> page(number).copy(autoCharactersPerMinute = 2_000) }
        assertEquals("tính theo tốc độ tự cuộn", 5, tracker.minutesLeft(auto(1), 10_000))
        tracker.onPage(auto(1), 10_000, 0L)
        assertFalse(tracker.onPage(auto(2), 10_000, 30_000L))
        assertEquals(1_000f, tracker.charactersPerMinute, 0f)
        assertEquals("tắt rồi thì về tốc độ của người đọc", 9, tracker.minutesLeft(page(2), 10_000))
    }

    @Test
    fun `counts only visible characters`() {
        val html = "<html><head><title>Bỏ</title><style>p{}</style></head><body><header>Một</header>\n\n  <p class=\"a\">Hai  ba</p><SCRIPT>x > y</SCRIPT></body></html>"
        assertEquals("Một Hai ba".length, countReadableCharacters(html))
        assertEquals(0, countReadableCharacters("<p"))
    }
}
