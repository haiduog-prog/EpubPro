package com.epubpro.core.reader.tts.scene

import com.epubpro.domain.model.SceneMood
import org.junit.Assert.assertEquals
import org.junit.Test
import java.text.Normalizer

/** Kiểm tra đoán cảnh bằng câu mẫu tự viết. */
class SceneMoodDetectorTest {

    private val battle = "Hai người lao vào giao chiến, kiếm khí chém nát bàn ghế."
    private val tense = "Hắn nín thở, sát khí quanh đây khiến hắn bất an."
    private val sad = "Nàng khóc nức nở, nước mắt thấm ướt vạt áo."
    private val calm = "Ông lão thong thả pha trà, khu vườn yên tĩnh."
    private val neutral = "Hôm sau bọn họ lên đường về thành."

    @Test
    fun `each mood is detected`() {
        listOf(
            battle to SceneMood.BATTLE,
            tense to SceneMood.TENSE,
            sad to SceneMood.SAD,
            calm to SceneMood.CALM
        ).forEach { (sentence, mood) ->
            assertEquals(List(3) { mood }, SceneMoodDetector.detect(List(3) { sentence }))
        }
    }

    @Test
    fun `decomposed and upper case text still counts`() {
        val text = Normalizer.normalize(battle.uppercase(), Normalizer.Form.NFD)

        assertEquals(List(2) { SceneMood.BATTLE }, SceneMoodDetector.detect(List(2) { text }))
    }

    @Test
    fun `a single weak hint stays calm`() {
        assertEquals(
            listOf(SceneMood.CALM, SceneMood.CALM),
            SceneMoodDetector.detect(listOf("Đứa bé khóc.", neutral))
        )
    }

    @Test
    fun `one paragraph alone never decides the scene`() {
        assertEquals(
            List(3) { SceneMood.CALM },
            SceneMoodDetector.detect(listOf(neutral, battle, neutral))
        )
    }

    @Test
    fun `common phrases with another meaning do not count`() {
        val text = "Hắn dở khóc dở cười, đành ngồi giết thời gian rồi đâm ra buồn ngủ."

        assertEquals(List(5) { SceneMood.CALM }, SceneMoodDetector.detect(List(5) { text }))
    }

    @Test
    fun `empty chapter and blank paragraphs`() {
        assertEquals(emptyList<SceneMood>(), SceneMoodDetector.detect(emptyList()))
        assertEquals(List(3) { SceneMood.CALM }, SceneMoodDetector.detect(listOf("", "   ", "***")))
    }

    @Test
    fun `keywords inside other words do not count`() {
        // "chémm", "giếtx", "khócc" không phải là trọn từ khóa.
        val text = "chémm giếtx khócc đâmsầm"

        assertEquals(List(3) { SceneMood.CALM }, SceneMoodDetector.detect(List(3) { text }))
    }

    @Test
    fun `alternating hints do not flip the mood back and forth`() {
        val paragraphs = List(10) { battle } + List(16) { if (it % 2 == 0) tense else battle }

        val moods = SceneMoodDetector.detect(paragraphs)
        val changes = moods.zipWithNext().count { (a, b) -> a != b }

        assertEquals(SceneMood.BATTLE, moods.first())
        assertEquals(true, changes <= 1)
    }

    @Test
    fun `a long quiet stretch returns to calm`() {
        val moods = SceneMoodDetector.detect(List(5) { battle } + List(20) { neutral })

        assertEquals(SceneMood.BATTLE, moods.first())
        assertEquals(SceneMood.CALM, moods.last())
    }
}
