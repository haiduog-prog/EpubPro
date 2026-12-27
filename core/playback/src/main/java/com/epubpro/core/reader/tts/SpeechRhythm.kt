package com.epubpro.core.reader.tts

import com.epubpro.domain.model.ReadingRhythm
import com.epubpro.domain.model.SceneMood
import java.text.Normalizer
import java.util.Locale

/**
 * Nhịp của một câu.
 *
 * @property pauseBeforeMs Khoảng lặng thêm trước câu, tính ở tốc độ 1.0.
 * @property speedFactor Hệ số nhân với tốc độ đang chọn.
 */
data class SpeechDelivery(val pauseBeforeMs: Int = 0, val speedFactor: Float = 1f)

/**
 * Chọn khoảng nghỉ và độ nhanh chậm của từng câu theo dấu câu, lời dẫn và loại cảnh. Chỉ dùng quy tắc chữ trên máy;
 * không thấy dấu hiệu nào thì giữ nhịp thường.
 */
object SpeechRhythm {

    /**
     * Câu cần đọc cùng những gì vừa đọc trước nó, toàn bộ là chữ hiển thị.
     *
     * @property paragraph Các câu của đoạn đang đọc.
     * @property index Vị trí câu cần đọc trong [paragraph].
     * @property previousParagraph Các câu của đoạn đọc trước đó, rỗng ở đầu chương.
     * @property crossesSceneBreak Giữa hai đoạn có dòng ngắt cảnh như `***`.
     * @property mood Loại cảnh của đoạn đang đọc.
     * @property previousMood Loại cảnh của đoạn trước.
     */
    class Moment(
        val paragraph: List<String>,
        val index: Int,
        val previousParagraph: List<String> = emptyList(),
        val crossesSceneBreak: Boolean = false,
        val mood: SceneMood = SceneMood.CALM,
        val previousMood: SceneMood = mood
    )

    /**
     * Chọn nhịp cho một câu.
     *
     * @param level Mức người dùng chọn.
     * @param moment Câu và ngữ cảnh.
     * @return Nhịp của câu; nhịp thường khi tắt hoặc khi không có dấu hiệu.
     */
    fun deliver(level: ReadingRhythm, moment: Moment): SpeechDelivery {
        if (level == ReadingRhythm.OFF || moment.index !in moment.paragraph.indices) return SpeechDelivery()
        val dialogue = SpeechPlanner.dialogueSentences(moment.paragraph)
        val isDialogue = moment.index in dialogue
        val isWhisper = isDialogue && isWhispered(moment.paragraph)
        return SpeechDelivery(
            pauseBeforeMs = pauseBefore(level, moment, isDialogue, isWhisper),
            speedFactor = if (level == ReadingRhythm.CLEAR) tempo(moment, isDialogue, isWhisper) else 1f
        )
    }

    /**
     * Cho biết một dòng chỉ là dấu ngắt cảnh, không có chữ hay số.
     *
     * @param text Chữ gốc của dòng.
     * @return `true` với những dòng như `***` hoặc `---`.
     */
    fun isSceneBreak(text: String): Boolean = text.isNotBlank() && text.none { it.isLetterOrDigit() }

    /**
     * Tính khoảng nghỉ thêm: lấy dấu hiệu mạnh nhất, không cộng dồn để câu nhiều dấu hiệu không bị nghỉ quá dài.
     *
     * @param level Mức người dùng chọn.
     * @param moment Câu và ngữ cảnh.
     * @param isDialogue Câu có lời thoại.
     * @param isWhisper Lời thoại là lời thì thầm.
     * @return Số mili giây ở tốc độ 1.0.
     */
    private fun pauseBefore(level: ReadingRhythm, moment: Moment, isDialogue: Boolean, isWhisper: Boolean): Int {
        val startsParagraph = moment.index == 0
        val previous = if (startsParagraph) {
            moment.previousParagraph.lastOrNull { it.isNotBlank() }
        } else {
            moment.paragraph[moment.index - 1]
        } ?: return 0

        val cues = ArrayList<Pause>()
        if (startsParagraph) {
            val before = SpeechPlanner.dialogueSentences(moment.previousParagraph)
            val wasDialogue = moment.previousParagraph.lastIndex in before
            when {
                moment.crossesSceneBreak -> cues += Pause.SCENE
                moment.mood != moment.previousMood -> cues += Pause.MOOD
                // Đang đánh nhau thì giữ nhịp dồn.
                moment.mood == SceneMood.BATTLE -> Unit
                isDialogue || wasDialogue -> cues += Pause.TURN
                else -> cues += Pause.PARAGRAPH
            }
        }
        endingPause(previous)?.takeIf { moment.mood != SceneMood.BATTLE }?.let { cues += it }
        if (isWhisper) cues += Pause.WHISPER
        return cues.maxOfOrNull { if (level == ReadingRhythm.CLEAR) it.clearMs else it.lightMs } ?: 0
    }

    /**
     * Khoảng nghỉ theo dấu kết thúc của câu vừa đọc.
     *
     * @param sentence Câu vừa đọc.
     * @return Loại khoảng nghỉ, `null` với dấu chấm và dấu phẩy thường.
     */
    private fun endingPause(sentence: String): Pause? {
        val end = sentence.trimEnd { it.isWhitespace() || it in CLOSING_QUOTES }
        return when {
            end.endsWith('…') || end.endsWith("...") -> Pause.ELLIPSIS
            end.endsWith('?') || end.endsWith("?!") -> Pause.QUESTION
            end.endsWith('!') -> Pause.EXCLAMATION
            else -> null
        }
    }

    /**
     * Chọn độ nhanh chậm của câu.
     *
     * @param moment Câu và ngữ cảnh.
     * @param isDialogue Câu có lời thoại.
     * @param isWhisper Lời thoại là lời thì thầm.
     * @return Hệ số quanh 1, lệch tối đa 7% để giọng không méo.
     */
    private fun tempo(moment: Moment, isDialogue: Boolean, isWhisper: Boolean): Float = when {
        isWhisper -> 0.93f
        moment.mood == SceneMood.BATTLE -> 1.06f
        moment.mood == SceneMood.TENSE && !isDialogue -> 1.03f
        moment.mood == SceneMood.SAD -> 0.94f
        else -> 1f
    }

    /**
     * Cho biết lời dẫn của đoạn có nói người nói đang hạ giọng hay không.
     *
     * @param paragraph Các câu của đoạn.
     * @return `true` khi mệnh đề nói có từ như "thì thầm" mà không bị phủ định.
     */
    private fun isWhispered(paragraph: List<String>): Boolean =
        SpeechPlanner.speechClauses(paragraph.joinToString(" ")).any { clause ->
            val text = Normalizer.normalize(clause, Normalizer.Form.NFC).lowercase(Locale.ROOT)
            WHISPER.containsMatchIn(text) && !NEGATION.containsMatchIn(text)
        }

    /**
     * Các loại khoảng nghỉ.
     *
     * @property lightMs Mức nhẹ.
     * @property clearMs Mức rõ.
     */
    private enum class Pause(val lightMs: Int, val clearMs: Int) {
        SCENE(700, 1_100),
        MOOD(250, 450),
        TURN(120, 240),
        PARAGRAPH(80, 180),
        ELLIPSIS(150, 320),
        QUESTION(120, 260),
        EXCLAMATION(60, 140),
        WHISPER(100, 220)
    }

    private const val CLOSING_QUOTES = "”\"»」』)’'"
    private val WHISPER = words(
        "thì thầm|thầm thì|nói thầm|nói nhỏ|nói khẽ|khẽ nói|nhỏ giọng|hạ giọng|thấp giọng|khẽ hỏi|khẽ đáp|" +
            "nhỏ tiếng|ghé tai|lẩm bẩm"
    )
    private val NEGATION = words("không|chẳng|chưa|đừng")

    /**
     * Tạo regex khớp trọn một trong các cụm từ.
     *
     * @param phrases Các cụm viết thường, ngăn bằng `|`.
     * @return Regex có ranh giới từ Unicode.
     */
    private fun words(phrases: String): Regex =
        Regex("""(?<![\p{L}\p{M}\p{N}])(?:""" + Normalizer.normalize(phrases, Normalizer.Form.NFC) + """)(?![\p{L}\p{M}\p{N}])""")
}
