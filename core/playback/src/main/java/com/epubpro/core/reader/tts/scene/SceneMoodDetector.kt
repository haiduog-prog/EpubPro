package com.epubpro.core.reader.tts.scene

import com.epubpro.domain.model.SceneMood
import java.text.Normalizer
import java.util.Locale

/**
 * Đoán loại cảnh của từng đoạn bằng từ khóa tiếng Việt (truyện dịch và convert). Chỉ tính trọn từ, chấm trên cửa sổ
 * khoảng mười đoạn và có độ trễ để loại cảnh không nhảy qua lại. Không đủ dấu hiệu thì là [SceneMood.CALM].
 */
object SceneMoodDetector {

    /**
     * Chấm loại cảnh cho cả chương. Chạy ngoài main thread.
     *
     * @param paragraphs Chữ hiển thị của các đoạn theo thứ tự.
     * @return Loại cảnh của từng đoạn, cùng số phần tử với [paragraphs].
     */
    fun detect(paragraphs: List<String>): List<SceneMood> {
        val hits = paragraphs.map(::countHits)
        var current = SceneMood.CALM
        return paragraphs.indices.map { index ->
            val scores = IntArray(SceneMood.entries.size)
            val window = maxOf(0, index - PARAGRAPHS_BEFORE)..minOf(paragraphs.lastIndex, index + PARAGRAPHS_AFTER)
            for (near in window) {
                for (mood in scores.indices) scores[mood] += hits[near][mood]
            }
            current = next(current, scores)
            current
        }
    }

    /**
     * Chọn loại cảnh kế tiếp từ điểm của cửa sổ: chỉ đổi khi loại khác hơn rõ.
     *
     * @param current Loại cảnh đang chọn.
     * @param scores Điểm theo thứ tự [SceneMood].
     * @return Loại cảnh cho đoạn đang xét.
     */
    private fun next(current: SceneMood, scores: IntArray): SceneMood {
        val best = SceneMood.entries.maxBy { scores[it.ordinal] }
        val currentScore = scores[current.ordinal]
        return when {
            scores[best.ordinal] >= MIN_SCORE && scores[best.ordinal] >= currentScore + CLEAR_MARGIN -> best
            // Dấu hiệu của cảnh cũ gần như hết thì về yên bình.
            current != SceneMood.CALM && currentScore < KEEP_SCORE -> SceneMood.CALM
            else -> current
        }
    }

    /**
     * Đếm số cụm từ khóa của mỗi loại cảnh trong một đoạn.
     *
     * @param paragraph Chữ của đoạn.
     * @return Số lần gặp theo thứ tự [SceneMood], mỗi loại tối đa [MAX_HITS_PER_PARAGRAPH] để một đoạn không quyết
     *   định cả cửa sổ.
     */
    private fun countHits(paragraph: String): IntArray {
        val words = Normalizer.normalize(paragraph, Normalizer.Form.NFC)
            .lowercase(Locale.ROOT)
            .split(NOT_A_WORD)
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .replace(NOT_A_HINT, "|")
            .split(' ')
        val counts = IntArray(SceneMood.entries.size)
        for (start in words.indices) {
            var phrase = ""
            for (end in start until minOf(words.size, start + MAX_PHRASE_WORDS)) {
                phrase = if (end == start) words[end] else "$phrase ${words[end]}"
                val mood = KEYWORDS[phrase] ?: continue
                counts[mood.ordinal] = minOf(counts[mood.ordinal] + 1, MAX_HITS_PER_PARAGRAPH)
            }
        }
        return counts
    }

    private const val PARAGRAPHS_BEFORE = 4
    private const val PARAGRAPHS_AFTER = 5
    private const val MIN_SCORE = 3
    private const val CLEAR_MARGIN = 2
    private const val KEEP_SCORE = 2
    private const val MAX_HITS_PER_PARAGRAPH = 2
    private const val MAX_PHRASE_WORDS = 3
    private val NOT_A_WORD = Regex("[^\\p{L}\\p{M}\\p{N}]+")

    /** Cụm quen thuộc chứa từ khóa nhưng mang nghĩa khác. */
    private val NOT_A_HINT = Regex(
        "(?<!\\S)(?:" + Normalizer.normalize(
            "dở khóc dở cười|cười ra nước mắt|giết thời gian|đâm ra",
            Normalizer.Form.NFC
        ) + ")(?!\\S)"
    )

    private val KEYWORDS: Map<String, SceneMood> = buildMap {
        fun add(mood: SceneMood, phrases: String) = phrases.split(",").forEach {
            put(Normalizer.normalize(it.trim(), Normalizer.Form.NFC), mood)
        }
        add(
            SceneMood.CALM,
            "yên tĩnh, yên bình, bình yên, thanh tĩnh, tĩnh lặng, thảnh thơi, nhàn nhã, thong thả, ấm áp, " +
                "uống trà, pha trà, thưởng trà, mỉm cười, dạo bước, tản bộ, ngắm, trò chuyện, dùng cơm, nghỉ ngơi"
        )
        add(
            SceneMood.TENSE,
            "nguy hiểm, nguy cơ, căng thẳng, lo lắng, bất an, sợ hãi, kinh hãi, hoảng sợ, hoảng hốt, run rẩy, " +
                "nín thở, sát khí, mai phục, rình rập, đuổi theo, truy sát, chạy trốn, cảnh giác, đề phòng, " +
                "uy hiếp, lạnh sống lưng, mồ hôi lạnh, tim đập"
        )
        add(
            SceneMood.BATTLE,
            "chiến đấu, giao chiến, giao thủ, đại chiến, chém, đâm, giết, sát chiêu, kiếm khí, kiếm quang, " +
                "đao quang, quyền phong, chưởng lực, một quyền, một chưởng, một kiếm, một đao, công kích, " +
                "tấn công, xuất thủ, đánh tới, nổ tung, ầm ầm, máu tươi, trọng thương"
        )
        add(
            SceneMood.SAD,
            "khóc, nước mắt, rơi lệ, lệ rơi, nghẹn ngào, nức nở, đau lòng, đau khổ, đau đớn, bi thương, " +
                "thương tâm, tuyệt vọng, buồn bã, u buồn, cô đơn, qua đời, ly biệt, vĩnh biệt, tang lễ, phần mộ"
        )
    }
}
