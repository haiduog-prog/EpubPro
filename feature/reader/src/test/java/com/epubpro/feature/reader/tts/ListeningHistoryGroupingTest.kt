package com.epubpro.feature.reader.tts

import com.epubpro.domain.model.ListeningMark
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Kiểm thử gom lịch sử nghe theo ngày. */
class ListeningHistoryGroupingTest {
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")

    /**
     * Tạo mốc nghe vào một giờ của tháng 12/2026.
     *
     * @param day Ngày trong tháng.
     * @param hour Giờ theo múi giờ của máy.
     * @return Mốc nghe.
     */
    private fun mark(day: Int, hour: Int) = ListeningMark(
        recordedAt = LocalDateTime.of(2026, 12, day, hour, 30).atZone(zone).toInstant().toEpochMilli(),
        chapterIndex = 0,
        paragraphIndex = hour,
        fraction = 0f,
        text = ""
    )

    @Test
    fun splitsANightAtLocalMidnight() {
        val marks = listOf(mark(25, 1), mark(25, 0), mark(24, 23), mark(20, 8))

        val days = groupByDay(marks, zone)

        assertEquals(listOf(25, 24, 20).map { LocalDate.of(2026, 12, it) }, days.map { it.first })
        assertEquals(marks, days.flatMap { it.second })
    }
}
