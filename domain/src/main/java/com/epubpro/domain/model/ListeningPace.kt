package com.epubpro.domain.model

/**
 * Tốc độ nghe đang chọn, dùng để ước tính nghe một chương hết bao lâu.
 *
 * Ước tính cố ý hơi thấp hơn thực tế, vì báo dư giờ nghe thì người đi đường xa sẽ hết chương giữa chừng.
 *
 * @property speed Tốc độ đọc.
 * @property rhythm Mức nghỉ giữa các đoạn và lời thoại.
 * @property measuredCharactersPerSecond Tốc độ thật của giọng đang chọn, quy về tốc độ 1.0 và đã gồm các khoảng nghỉ;
 *   `null` khi chưa nghe giọng này đủ lâu để đo.
 */
data class ListeningPace(
    val speed: Float = 1f,
    val rhythm: ReadingRhythm = ReadingRhythm.OFF,
    val measuredCharactersPerSecond: Int? = null
) {
    /**
     * Ước tính nghe hết một chương bao lâu.
     *
     * @param content Chữ của chương.
     * @param fromParagraph Đoạn bắt đầu nghe, đánh số như màn đọc; các đoạn trước đó không tính.
     * @return Mili-giây.
     */
    fun durationMs(content: String, fromParagraph: Int = 0): Long {
        val paragraphs = ReaderParagraphSegmenter.splitParagraphs(content).drop(fromParagraph.coerceAtLeast(0))
        if (measuredCharactersPerSecond != null) {
            return (paragraphs.sumOf { it.length } * 1_000L * MEASURED_SAFETY / measuredCharactersPerSecond / safeSpeed).toLong()
        }
        var wasDialogue = false
        val milliseconds = paragraphs.sumOf { paragraph ->
            val isDialogue = paragraph.any { it in DIALOGUE_QUOTES } || paragraph.trimStart().firstOrNull() in DIALOGUE_DASHES
            val pause = pauseMs(isTurn = isDialogue || wasDialogue)
            wasDialogue = isDialogue
            paragraph.length * 1_000L / CHARACTERS_PER_SECOND + pause
        }
        return (milliseconds / safeSpeed).toLong()
    }

    private val safeSpeed: Float get() = speed.coerceAtLeast(MIN_SPEED)

    /**
     * Khoảng nghỉ trước một đoạn, theo mức thấp nhất mà máy đọc dùng ở mỗi kiểu nhịp.
     *
     * @param isTurn `true` khi đoạn này hoặc đoạn trước là lời thoại.
     * @return Mili-giây ở tốc độ 1.0.
     */
    private fun pauseMs(isTurn: Boolean): Long = when (rhythm) {
        ReadingRhythm.OFF -> 0L
        ReadingRhythm.LIGHT -> if (isTurn) 120L else 80L
        ReadingRhythm.CLEAR -> if (isTurn) 240L else 180L
    }

    private companion object {
        /** Bằng giọng nhanh nhất đã đo (Ngọc Huyền), vì giọng chậm hơn thì chỉ dư giờ chứ không thiếu. */
        const val CHARACTERS_PER_SECOND = 20
        const val MEASURED_SAFETY = 0.95
        const val MIN_SPEED = 0.5f
        const val DIALOGUE_QUOTES = "“”\"「『"
        val DIALOGUE_DASHES = setOf('-', '–', '—')
    }
}
