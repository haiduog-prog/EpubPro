package com.epubpro.feature.reader.who

import com.epubpro.core.reader.tts.SpeechPlanner
import com.epubpro.domain.model.TtsChunk
import com.epubpro.feature.reader.recap.StoryRecapBuilder

/**
 * Một câu trích nguyên văn có nhắc tới nhân vật, đủ thông tin để nhảy tới.
 *
 * @property chapterIndex Vị trí chương trong sách.
 * @property chapterTitle Tên chương.
 * @property text Chữ của câu.
 * @property paragraphIndex Đoạn chứa câu.
 * @property fraction Phần đoạn đứng trước câu (`0f..1f`).
 */
data class CharacterQuote(
    val chapterIndex: Int,
    val chapterTitle: String,
    val text: String,
    val paragraphIndex: Int,
    val fraction: Float
)

/**
 * Phần giới thiệu một nhân vật, chỉ lấy từ chữ đã đọc.
 *
 * @property name Tên đã tra.
 * @property quotes Từ 1 tới 5 câu theo thứ tự truyện; câu đầu là lần đầu tên xuất hiện.
 * @property latest Câu gần chỗ đang đọc nhất, `null` nếu đã nằm trong [quotes].
 * @property chapterCount Số chương đã đọc có tên; `null` khi không đếm được.
 */
data class CharacterIntro(
    val name: String,
    val quotes: List<CharacterQuote>,
    val latest: CharacterQuote?,
    val chapterCount: Int?
)

/**
 * Chữ đã đọc của một chương.
 *
 * @property index Vị trí chương trong sách.
 * @property title Tên chương.
 * @property sentences Câu đã lọc hiển thị; chương đang đọc chỉ gồm phần trước mốc.
 */
internal data class IntroChapter(val index: Int, val title: String, val sentences: List<TtsChunk>)

/** Chọn câu trích giới thiệu nhân vật. Chỉ trích nguyên văn nên không bịa thêm chi tiết nào. */
internal object CharacterIntroBuilder {

    private const val EXTRA_QUOTES = 4
    private const val MIN_LENGTH = 30
    private const val MAX_LENGTH = 220
    private const val MAX_SIMILARITY = 0.6
    private const val SIGNAL_SCORE = 2

    private val INTRO_SIGNAL = Regex(
        """(?<![\p{L}\p{M}])(là|vốn|tên|gọi là|đệ tử|con trai|con gái|trưởng lão|dung mạo|thân phận|xuất thân|tuổi)(?![\p{L}\p{M}])""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Một câu có tên.
     *
     * @property quote Câu trích.
     * @property isDialogue `true` nếu câu có lời thoại.
     */
    private class Mention(val quote: CharacterQuote, val isDialogue: Boolean)

    /**
     * Kiểm tra chương có câu truyện nào nhắc tới tên, không tính đoạn chỉ ghi tên chương.
     *
     * @param chapter Chữ đã đọc của chương.
     * @param matcher Tên cần tìm.
     * @return `true` nếu có câu trích được.
     */
    fun hasMention(chapter: IntroChapter, matcher: StoryNameMatcher): Boolean =
        mentions(chapter, matcher).isNotEmpty()

    /**
     * Chọn câu giới thiệu: luôn có câu đầu tiên chứa tên, thêm tối đa 4 câu dẫn chuyện không trùng ý,
     * ưu tiên câu có dấu hiệu giới thiệu và độ dài vừa phải.
     *
     * @param matcher Tên cần tìm.
     * @param opening Các chương đầu tiên có tên, theo thứ tự truyện.
     * @param latest Chương có tên gần chỗ đọc nhất; `null` thì lấy chương cuối của [opening].
     * @param chapterCount Số chương có tên, nếu đếm được.
     * @return Phần giới thiệu, hoặc `null` khi không câu nào chứa tên.
     */
    fun build(
        matcher: StoryNameMatcher,
        opening: List<IntroChapter>,
        latest: IntroChapter?,
        chapterCount: Int?
    ): CharacterIntro? {
        val all = opening.flatMap { mentions(it, matcher) }
        val first = all.firstOrNull() ?: return null
        val ranked = all.drop(1).filterNot { it.isDialogue }.sortedByDescending { score(it.quote.text) }
        val picked = arrayListOf(first.quote)
        for (mention in ranked) {
            if (picked.size > EXTRA_QUOTES) break
            val words = StoryRecapBuilder.words(mention.quote.text).toSet()
            val isRepeat = picked.any {
                StoryRecapBuilder.similarity(StoryRecapBuilder.words(it.text).toSet(), words) > MAX_SIMILARITY
            }
            if (!isRepeat) picked += mention.quote
        }
        val quotes = picked.sortedBy { quote -> all.indexOfFirst { it.quote === quote } }
        val last = (latest ?: opening.last()).let { mentions(it, matcher).lastOrNull()?.quote }
        return CharacterIntro(matcher.name, quotes, last?.takeUnless { it in quotes }, chapterCount)
    }

    /**
     * @param text Câu cần chấm.
     * @return Điểm ưu tiên: dấu hiệu giới thiệu nặng hơn độ dài vừa phải.
     */
    private fun score(text: String): Int =
        (if (INTRO_SIGNAL.containsMatchIn(text)) SIGNAL_SCORE else 0) +
            (if (text.length in MIN_LENGTH..MAX_LENGTH) 1 else 0)

    /**
     * Liệt kê các câu có tên của một chương theo thứ tự truyện.
     *
     * @param chapter Chữ đã đọc của chương.
     * @param matcher Tên cần tìm.
     * @return Các câu có tên, kèm việc câu có lời thoại hay không.
     */
    private fun mentions(chapter: IntroChapter, matcher: StoryNameMatcher): List<Mention> =
        StoryRecapBuilder.storyParagraphs(chapter.sentences, chapter.title).flatMap { paragraph ->
            val dialogue = SpeechPlanner.dialogueSentences(paragraph.map { it.text })
            paragraph.mapIndexedNotNull { position, sentence ->
                if (!matcher.isIn(sentence.text)) return@mapIndexedNotNull null
                val quote = CharacterQuote(
                    chapterIndex = chapter.index,
                    chapterTitle = chapter.title,
                    text = sentence.text.trim(),
                    paragraphIndex = sentence.paragraphIndex,
                    fraction = sentence.startFraction
                )
                Mention(quote, position in dialogue)
            }
        }
}
