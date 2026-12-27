package com.epubpro.core.reader.tts

import com.epubpro.core.reader.tts.SpeechRhythm.Moment
import com.epubpro.domain.model.ReadingRhythm.CLEAR
import com.epubpro.domain.model.ReadingRhythm.LIGHT
import com.epubpro.domain.model.ReadingRhythm.OFF
import com.epubpro.domain.model.SceneMood
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm tra nhịp đọc theo ngữ cảnh. Mọi câu mẫu là câu tự viết. */
class SpeechRhythmTest {

    private val plain = listOf("Trời đã về chiều.", "Gió thổi qua hàng trúc.")

    @Test
    fun `turning it off or having no cue keeps the usual pace`() {
        val busy = Moment(listOf("“Ai đó?”", "Hắn thì thầm."), 0, plain, crossesSceneBreak = true)
        assertEquals(SpeechDelivery(), SpeechRhythm.deliver(OFF, busy))
        listOf(LIGHT, CLEAR).forEach { level ->
            assertEquals(SpeechDelivery(), SpeechRhythm.deliver(level, Moment(plain, 1)))
            assertEquals("Đầu chương không nghỉ", SpeechDelivery(), SpeechRhythm.deliver(level, Moment(plain, 0)))
        }
    }

    @Test
    fun `a scene break pauses longest and clear pauses longer than light`() {
        val pauses = listOf(
            Moment(plain, 0, plain, crossesSceneBreak = true),
            Moment(plain, 0, plain, mood = SceneMood.SAD, previousMood = SceneMood.CALM),
            Moment(listOf("“Đi thôi.”"), 0, plain),
            Moment(plain, 0, plain)
        )
        listOf(LIGHT, CLEAR).forEach { level ->
            val values = pauses.map { SpeechRhythm.deliver(level, it).pauseBeforeMs }
            assertEquals(values.sortedDescending(), values)
            assertEquals(values.size, values.distinct().size)
        }
        pauses.forEach {
            assertTrue(SpeechRhythm.deliver(CLEAR, it).pauseBeforeMs > SpeechRhythm.deliver(LIGHT, it).pauseBeforeMs)
        }
    }

    @Test
    fun `questions and trailing dots leave room even inside quotes`() {
        assertEquals(120, SpeechRhythm.deliver(LIGHT, Moment(listOf("“Ngươi là ai?”", "Hắn hỏi."), 1)).pauseBeforeMs)
        assertEquals(150, SpeechRhythm.deliver(LIGHT, Moment(listOf("Hắn nhìn xa xăm...", "Rồi đi."), 1)).pauseBeforeMs)
    }

    @Test
    fun `battle keeps sentences close and only clear changes the speed`() {
        val fight = Moment(plain, 0, listOf("Kiếm khí ập tới!"), mood = SceneMood.BATTLE)
        assertEquals(SpeechDelivery(), SpeechRhythm.deliver(LIGHT, fight))
        val clear = SpeechRhythm.deliver(CLEAR, fight)
        assertEquals(0, clear.pauseBeforeMs)
        assertTrue(clear.speedFactor > 1f)
        assertTrue(SpeechRhythm.deliver(CLEAR, Moment(plain, 1, mood = SceneMood.SAD)).speedFactor < 1f)
    }

    @Test
    fun `a whisper slows only the words spoken`() {
        val whisper = listOf("Nàng thì thầm: “Đừng lên tiếng.”", "Cả hai nín thở.")
        assertTrue(SpeechRhythm.deliver(CLEAR, Moment(whisper, 0, plain)).speedFactor < 1f)
        assertEquals(1f, SpeechRhythm.deliver(CLEAR, Moment(whisper, 1)).speedFactor)
        val aloud = listOf("Nàng không hạ giọng nói: “Đi thôi.”")
        assertEquals(1f, SpeechRhythm.deliver(CLEAR, Moment(aloud, 0, plain)).speedFactor)
    }

    @Test
    fun `only lines without words are scene breaks`() {
        assertTrue(listOf("***", "* * *", "———", "◇◇◇").all(SpeechRhythm::isSceneBreak))
        assertFalse(listOf("", "  ", "1.", "*hắn*").any(SpeechRhythm::isSceneBreak))
    }
}
