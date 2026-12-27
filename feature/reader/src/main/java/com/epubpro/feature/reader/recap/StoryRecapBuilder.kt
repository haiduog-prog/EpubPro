package com.epubpro.feature.reader.recap

import com.epubpro.core.reader.filter.ContentSanitizer
import com.epubpro.core.reader.filter.WholeParagraphFilter
import com.epubpro.core.reader.tts.SpeechPlanner
import com.epubpro.core.reader.tts.TtsSentenceSegmenter
import com.epubpro.core.reader.tts.TtsTextParser
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.TtsChunk
import java.text.Normalizer
import java.util.Locale

/**
 * Chữ đã đọc của một chương, dùng làm nguồn cho phần nhắc lại.
 *
 * @property title Tên chương.
 * @property sentences Các câu theo thứ tự truyện, đã lọc chữ; chương đang đọc chỉ gồm phần trước trang đang xem.
 */
data class RecapChapter(val title: String, val sentences: List<TtsChunk>)

/**
 * Các câu được trích của một chương.
 *
 * @property title Tên chương.
 * @property sentences Câu trích nguyên văn theo thứ tự truyện.
 */
data class RecapSection(val title: String, val sentences: List<String>)

/**
 * Phần nhắc lại truyện.
 *
 * @property sections Câu trích theo chương, chương cũ trước.
 * @property latest Những câu nằm ngay trước chỗ đang đọc.
 */
data class StoryRecap(val sections: List<RecapSection>, val latest: List<String>) {
    /**
     * Các câu để nghe theo thứ tự truyện, không đọc tên chương, đã áp quy tắc phát âm như khi nghe sách.
     *
     * @param preferences Cấu hình lọc đầy đủ của người đọc (chưa qua [ContentFilterPreferences.forDisplay]).
     *        Câu trích đã qua quy tắc hiển thị nên ở đây chỉ áp quy tắc phát âm.
     * @return Các câu cần đọc.
     */
    fun spokenSentences(preferences: ContentFilterPreferences): List<String> {
        val speechRules = preferences.forSpeech()
        return (sections.flatMap { it.sentences } + latest).map { ContentSanitizer.sanitize(it, speechRules) }
    }
}

/**
 * Chọn vài câu có sẵn để nhắc lại truyện. Chỉ trích nguyên văn nên không bịa thêm chi tiết nào.
 */
object StoryRecapBuilder {

    /**
     * Tách HTML chương thành câu, cùng cách đánh số đoạn với trang đọc, và áp bộ lọc hiển thị.
     *
     * @param html HTML chương đang dùng.
     * @param displayRules Bộ lọc hiển thị của người đọc.
     * @return Các câu theo thứ tự truyện; câu bị lọc hết vẫn giữ với chữ rỗng.
     */
    fun sentences(html: String, displayRules: ContentFilterPreferences): List<TtsChunk> {
        val sentences = TtsSentenceSegmenter.segment(TtsTextParser.parseHtmlToChunks(html))
        val wholeParagraphs = WholeParagraphFilter(sentences, displayRules)
        return sentences.mapIndexed { index, sentence ->
            sentence.copy(
                text = wholeParagraphs.textFor(index) ?: ContentSanitizer.sanitize(sentence.text, displayRules)
            )
        }
    }

    /**
     * Chỉ giữ những câu nằm hẳn trước trang đang xem.
     *
     * Ở đoạn vắt trang, câu phải kết thúc trong phần đã qua theo cả vị trí trong chữ gốc lẫn trong chữ đã lọc,
     * vì trang đo phần đó trên chữ đã lọc.
     *
     * @param sentences Toàn bộ câu của chương.
     * @param paragraphIndex Đoạn đầu tiên của trang đang xem.
     * @param fraction Phần của đoạn đó đã nằm ở các trang trước (`0f..1f`).
     * @return Các câu đã đọc.
     */
    fun sentencesBeforePage(sentences: List<TtsChunk>, paragraphIndex: Int, fraction: Float): List<TtsChunk> {
        val before = sentences.filter { it.paragraphIndex < paragraphIndex }
        val boundary = sentences.filter { it.paragraphIndex == paragraphIndex && it.text.isNotBlank() }
        val length = boundary.sumOf { it.text.length + 1 } - 1
        var end = -1
        val passed = boundary.takeWhile {
            end += it.text.length + 1
            it.endFraction <= fraction && end.toFloat() / length <= fraction + FRACTION_ROUNDING
        }
        return before + passed
    }

    /**
     * Dựng phần nhắc lại từ chữ đã đọc.
     *
     * @param chapters Các chương theo thứ tự truyện; chương cuối đã cắt trước trang đang xem.
     * @return Phần nhắc lại, hoặc `null` khi chưa đủ chữ.
     */
    fun build(chapters: List<RecapChapter>): StoryRecap? {
        val all = chapters.flatMapIndexed { chapterPosition, chapter ->
            storyParagraphs(chapter.sentences, chapter.title).flatMap { paragraph ->
                val texts = paragraph.map { it.text }
                val dialogue = SpeechPlanner.dialogueSentences(texts)
                texts.mapIndexed { index, text -> Sentence(chapterPosition, text.trim(), index in dialogue) }
            }
        }.filter { sentence -> sentence.text.any { it.isLetter() } }
        if (all.size <= LATEST_SENTENCES) return null

        val latest = all.takeLast(LATEST_SENTENCES)
        val latestWords = latest.map { it.words }
        val latestTexts = latest.mapTo(HashSet()) { it.text }
        val candidates = all.dropLast(LATEST_SENTENCES).withIndex().filter { (_, sentence) ->
            !sentence.isDialogue && sentence.text.length in MIN_LENGTH..MAX_LENGTH && sentence.text !in latestTexts
        }

        val frequency = all.flatMap { it.words }.groupingBy { it }.eachCount()
        val maxFrequency = frequency.values.maxOrNull() ?: return null
        val repeatedNames = all.flatMap { it.names }.groupingBy { it }.eachCount()
            .filterValues { it >= 2 }.keys

        val ranked = candidates.sortedByDescending { (_, sentence) ->
            score(sentence, frequency, maxFrequency, repeatedNames, chapters.size)
        }
        val picked = ArrayList<IndexedValue<Sentence>>()
        ranked.forEach { candidate ->
            val words = candidate.value.words
            if (picked.count { it.value.chapter == candidate.value.chapter } < SENTENCES_PER_CHAPTER &&
                picked.none { similarity(it.value.words, words) > MAX_SIMILARITY } &&
                latestWords.none { similarity(it, words) > MAX_SIMILARITY }
            ) {
                picked += candidate
            }
        }
        if (picked.size < MIN_PICKED) return null

        val sections = picked.sortedBy { it.index }
            .groupBy { it.value.chapter }
            .map { (chapter, sentences) -> RecapSection(chapters[chapter].title, sentences.map { it.value.text }) }
        return StoryRecap(sections, latest.map { it.text })
    }

    /**
     * Gom câu theo đoạn và bỏ đoạn đầu chương chỉ ghi lại tên chương.
     *
     * @param sentences Các câu của chương theo thứ tự.
     * @param title Tên chương trong mục lục.
     * @return Các đoạn còn lại, mỗi đoạn là các câu theo thứ tự.
     */
    internal fun storyParagraphs(sentences: List<TtsChunk>, title: String): List<List<TtsChunk>> =
        sentences.groupBy { it.paragraphIndex }.values.filterIndexed { position, paragraph ->
            position >= HEADING_PARAGRAPHS || !isHeading(paragraph.joinToString(" ") { it.text }, title)
        }

    /**
     * Nhận ra đoạn chỉ ghi lại tên chương ở đầu chương, vì tên đó đã có sẵn trên từng phần trích.
     *
     * @param paragraph Chữ của cả đoạn.
     * @param title Tên chương trong mục lục.
     * @return `true` nếu đoạn trùng tên chương hoặc có dạng "Chương 5: …".
     */
    internal fun isHeading(paragraph: String, title: String): Boolean {
        val words = words(paragraph)
        return words.isNotEmpty() && words == words(title) ||
            paragraph.length <= MAX_HEADING_LENGTH && NUMBERED_HEADING.containsMatchIn(paragraph.trim())
    }

    /**
     * Tách các từ để so chữ mà không vướng dấu câu hay chữ hoa.
     *
     * @param text Chữ cần tách.
     * @return Các từ chữ thường theo thứ tự.
     */
    internal fun words(text: String): List<String> =
        WORD.findAll(Normalizer.normalize(text, Normalizer.Form.NFC)).map { it.value.lowercase(Locale.ROOT) }.toList()

    /**
     * Một câu đang được xét, kèm từ và tên riêng đã tách.
     *
     * @property chapter Vị trí chương trong danh sách đầu vào.
     * @property text Chữ của câu.
     * @property isDialogue `true` nếu câu có lời thoại.
     */
    private class Sentence(val chapter: Int, val text: String, val isDialogue: Boolean) {
        private val tokens: List<String> =
            WORD.findAll(Normalizer.normalize(text, Normalizer.Form.NFC)).map { it.value }.toList()

        /** Các từ có nghĩa, chữ thường, đã bỏ từ dừng. */
        val words: Set<String> = tokens.map { it.lowercase(Locale.ROOT) }.filterNotTo(HashSet()) { it in STOP_WORDS }

        /** Từ viết hoa không đứng đầu câu, coi là tên riêng. */
        val names: List<String> = tokens.drop(1)
            .filter { it.first().isUpperCase() && it.lowercase(Locale.ROOT) !in STOP_WORDS }
    }

    /**
     * Chấm điểm một câu: càng nhiều từ hay lặp, nhiều tên riêng quen và càng gần chỗ đang đọc thì càng cao.
     *
     * @param sentence Câu cần chấm.
     * @param frequency Số lần xuất hiện của từng từ trong phần đã đọc.
     * @param maxFrequency Số lần của từ hay gặp nhất.
     * @param repeatedNames Tên riêng xuất hiện từ hai lần.
     * @param chapterCount Số chương đầu vào.
     * @return Điểm, có thể âm.
     */
    private fun score(
        sentence: Sentence,
        frequency: Map<String, Int>,
        maxFrequency: Int,
        repeatedNames: Set<String>,
        chapterCount: Int
    ): Double {
        val centrality = if (sentence.words.isEmpty()) {
            0.0
        } else {
            sentence.words.sumOf { (frequency[it] ?: 0).toDouble() / maxFrequency } / sentence.words.size
        }
        val names = sentence.names.toSet().count { it in repeatedNames }.coerceAtMost(MAX_COUNTED_NAMES)
        val recency = (sentence.chapter + 1).toDouble() / chapterCount
        val lower = sentence.text.lowercase(Locale.ROOT)
        val startsWithPronoun = LEADING_PRONOUNS.any { lower.startsWith("$it ") }
        val isQuestion = sentence.text.trimEnd { it in CLOSING_MARKS }.endsWith('?')
        return centrality + names * NAME_WEIGHT + recency * RECENCY_WEIGHT -
            (if (startsWithPronoun) PRONOUN_PENALTY else 0.0) -
            (if (isQuestion) QUESTION_PENALTY else 0.0)
    }

    /**
     * Độ trùng ý của hai câu theo Jaccard.
     *
     * @param first Từ có nghĩa của câu thứ nhất.
     * @param second Từ có nghĩa của câu thứ hai.
     * @return Số từ chung chia cho tổng số từ khác nhau (`0..1`).
     */
    internal fun similarity(first: Set<String>, second: Set<String>): Double {
        val shared = first.count { it in second }
        val union = first.size + second.size - shared
        return if (union == 0) 0.0 else shared.toDouble() / union
    }

    private const val LATEST_SENTENCES = 2
    private const val SENTENCES_PER_CHAPTER = 3
    /** Ít câu trích hơn thế này thì coi như chưa đủ chữ để nhắc lại. */
    private const val MIN_PICKED = 3
    /** Tên chương chỉ nằm trong vài đoạn đầu. */
    private const val HEADING_PARAGRAPHS = 3
    private const val MAX_HEADING_LENGTH = 150
    private const val MIN_LENGTH = 30
    private const val MAX_LENGTH = 220
    private const val MAX_SIMILARITY = 0.5
    private const val MAX_COUNTED_NAMES = 3
    private const val NAME_WEIGHT = 0.2
    private const val RECENCY_WEIGHT = 0.3
    private const val PRONOUN_PENALTY = 0.3
    private const val QUESTION_PENALTY = 0.3
    private const val FRACTION_ROUNDING = 0.0001f
    private const val CLOSING_MARKS = "\"”»」』) "

    private val WORD = Regex("""[\p{L}\p{M}\p{N}]+""")

    private val NUMBERED_HEADING =
        Regex("""^(chương|hồi|quyển|tiết)\s+(thứ\s+)?\d+\s*([:.\-–—]|$)""", RegexOption.IGNORE_CASE)

    private val LEADING_PRONOUNS = listOf(
        "hắn", "nàng", "y", "nó", "họ", "gã", "chàng", "lão", "cô", "anh", "ông", "bà", "ta", "tôi"
    )

    private val STOP_WORDS = setOf(
        "à", "ai", "anh", "bà", "bên", "bị", "bởi", "các", "cái", "càng", "chỉ", "cho", "chưa", "chàng", "có",
        "còn", "cô", "cùng", "cũng", "của", "đã", "đang", "đây", "đến", "đều", "đi", "điều", "đó", "được", "gã",
        "gì", "hắn", "hay", "hơn", "họ", "không", "khi", "là", "lại", "lão", "lên", "lúc", "mà", "một", "mình",
        "nào", "nàng", "này", "nên", "nếu", "ngay", "người", "nhưng", "như", "những", "nó", "nữa", "ông", "qua",
        "ra", "rằng", "rất", "rồi", "sau", "sẽ", "ta", "tại", "thì", "thế", "theo", "tôi", "trên", "trong",
        "trước", "từ", "tới", "và", "vào", "vẫn", "vậy", "về", "vì", "với", "vừa", "xuống", "y"
    )
}
