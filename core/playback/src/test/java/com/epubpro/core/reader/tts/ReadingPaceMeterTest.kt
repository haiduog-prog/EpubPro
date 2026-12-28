package com.epubpro.core.reader.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Kiểm thử đo tốc độ đọc thật của giọng. */
class ReadingPaceMeterTest {
    private var time = 0L
    private val meter = ReadingPaceMeter { time }

    /** Đọc liên tiếp các câu 100 ký tự, mỗi câu 5 giây. */
    private fun read(count: Int, voice: String = "a", speed: Float = 1f): List<Float> = (1..count).mapNotNull {
        time += 5_000L
        meter.onSentenceDone(voice, 100, speed)
    }

    @Test
    fun measuresAfterEnoughTextAndNormalizesSpeed() {
        assertEquals("Câu đầu chỉ để lấy mốc", emptyList<Float>(), read(10))
        assertEquals(listOf(20f), read(1))
        assertEquals(listOf(20f), read(10))
        meter.reset()
        assertEquals(listOf(10f), read(11, speed = 2f))
    }

    @Test
    fun pauseAndVoiceChangeStartOver() {
        read(9)
        meter.reset()
        time += 600_000L
        assertEquals("Lúc nghỉ không được tính là đọc chậm", listOf(20f), read(11))
        read(9)
        assertEquals(emptyList<Float>(), read(10, voice = "b"))
    }

    @Test
    fun ignoresImpossiblePace() {
        repeat(30) {
            time += 100L
            assertNull(meter.onSentenceDone("a", 100, 1f))
        }
    }
}
