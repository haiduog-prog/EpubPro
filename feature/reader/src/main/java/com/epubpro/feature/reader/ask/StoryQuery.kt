package com.epubpro.feature.reader.ask

import com.epubpro.domain.model.CharacterVoice
import java.text.Normalizer
import java.util.Locale

/** Câu hỏi muốn biết chỗ nào trong truyện. */
internal enum class QueryFocus {
    /** Đoạn khớp nhất ở bất kỳ đâu. */
    RELEVANT,

    /** Lần sớm nhất. */
    FIRST,

    /** Lần gần đây nhất. */
    LATEST
}

/**
 * Một từ, cụm từ hoặc tên cần tìm.
 *
 * @property variants Các cách viết đã chuẩn hóa, khớp cách nào cũng được.
 * @property weight Độ quan trọng khi chấm điểm.
 * @property isName `true` khi là tên riêng.
 */
internal data class QueryTerm(val variants: List<String>, val weight: Double, val isName: Boolean = false)

/**
 * Câu hỏi đã tách thành thứ cần tìm. Chỉ dùng quy tắc chữ nên chạy được khi không có mạng.
 *
 * @property terms Các từ cần tìm; rỗng khi câu hỏi chung chung như "chuyện gì vừa xảy ra".
 * @property focus Muốn biết lần đầu, lần gần nhất hay bất kỳ chỗ nào.
 * @property ignoresAccents `true` khi người đọc gõ không dấu.
 */
internal class StoryQuery private constructor(
    val terms: List<QueryTerm>,
    val focus: QueryFocus,
    private val ignoresAccents: Boolean
) {
    /** Từ quan trọng nhất: hỏi lần đầu hay lần cuối thì đoạn phải nhắc tới đúng từ này. */
    val keyTerm: QueryTerm? = terms.maxByOrNull { it.weight }

    /** Tổng trọng số, để biết một đoạn khớp được bao nhiêu phần của câu hỏi. */
    val totalWeight: Double = terms.sumOf { it.weight }

    /**
     * Chuẩn hóa chữ truyện trước khi [count].
     *
     * @param text Chữ truyện.
     * @return Chữ thường, bỏ dấu nếu người đọc gõ không dấu.
     */
    fun prepare(text: String): String = normalize(text, ignoresAccents)

    /**
     * Đếm số lần một từ xuất hiện trọn từ.
     *
     * @param term Từ cần đếm.
     * @param prepared Chữ đã qua [prepare].
     * @return Số lần, tối đa [MAX_COUNT].
     */
    fun count(term: QueryTerm, prepared: String): Int {
        var found = 0
        for (variant in term.variants) {
            var at = prepared.indexOf(variant)
            while (at >= 0 && found < MAX_COUNT) {
                val end = at + variant.length
                val startsWord = at == 0 || !prepared[at - 1].isLetterOrDigit()
                val endsWord = end == prepared.length || !prepared[end].isLetterOrDigit()
                if (startsWord && endsWord || isHan(variant)) found++
                at = prepared.indexOf(variant, end)
            }
        }
        return found
    }

    companion object {
        private const val MAX_COUNT = 5
        private const val NAME_WEIGHT = 3.0
        private const val PHRASE_WEIGHT = 1.5
        private const val WORD_WEIGHT = 1.0
        private const val SELECTION_WEIGHT = 1.0
        private const val MAX_SELECTION_NAMES = 3
        private const val MAX_TERMS = 24

        /**
         * Phân tích câu hỏi.
         *
         * @param question Câu hỏi của người đọc.
         * @param selection Đoạn đang bôi đen, `null` khi hỏi chung về sách.
         * @param cast Nhân vật và các cách gọi mà người đọc đã tự gộp. Không dùng Book Bible làm nguồn bí danh vì
         *        việc hai tên là một người có thể là điều chưa đọc tới.
         * @return Thứ cần tìm.
         */
        fun of(question: String, selection: String? = null, cast: List<CharacterVoice> = emptyList()): StoryQuery {
            val text = Normalizer.normalize(question, Normalizer.Form.NFC)
            val folds = text.none { it.isLetter() && it.code > 127 }
            val plain = normalize(text, folds)
            val focus = when {
                FIRST_MARKS.any { it in plain || normalize(it, folds) in plain } -> QueryFocus.FIRST
                LATEST_MARKS.any { it in plain || normalize(it, folds) in plain } -> QueryFocus.LATEST
                else -> QueryFocus.RELEVANT
            }

            val names = LinkedHashMap<String, QueryTerm>()
            fun addName(name: String, weight: Double) {
                val person = cast.find { one -> one.allNames.any { it.equals(name, ignoreCase = true) } }
                val variants = (person?.allNames ?: listOf(name)).map { normalize(it, folds) }.distinct()
                names.getOrPut(variants.first()) { QueryTerm(variants, weight, isName = true) }
            }
            // Người đọc hay gõ tên viết thường nên so danh sách nhân vật trước.
            cast.flatMap { it.allNames }.sortedByDescending { it.length }.forEach { name ->
                if (containsWord(plain, normalize(name, folds))) addName(name, NAME_WEIGHT)
            }
            namesIn(text).forEach { addName(it, NAME_WEIGHT) }
            val asked = names.size
            if (selection != null) {
                namesIn(selection).take(MAX_SELECTION_NAMES).forEach { addName(it, SELECTION_WEIGHT) }
            }

            var rest = plain
            FIRST_MARKS.plus(LATEST_MARKS).map { normalize(it, folds) }.sortedByDescending { it.length }
                .forEach { rest = rest.replace(it, " . ") }
            names.values.take(asked).flatMap { it.variants }.sortedByDescending { it.length }
                .forEach { rest = rest.replace(it, " . ") }
            val stopWords = if (folds) FOLDED_STOP_WORDS else STOP_WORDS
            val terms = ArrayList(names.values)
            var previous: String? = null
            TOKEN.findAll(rest).forEach { token ->
                val word = token.value.takeIf { it != "." && it !in stopWords }
                if (word != null) {
                    terms += QueryTerm(listOf(word), WORD_WEIGHT)
                    previous?.let { terms += QueryTerm(listOf("$it $word"), PHRASE_WEIGHT) }
                }
                previous = word
            }
            return StoryQuery(terms.distinctBy { it.variants }.take(MAX_TERMS), focus, folds)
        }

        /**
         * Lấy các cụm viết hoa có vẻ là tên riêng.
         *
         * @param text Câu hỏi hoặc đoạn chữ.
         * @return Các tên theo thứ tự xuất hiện, bỏ từ thường chỉ viết hoa vì đứng đầu câu.
         */
        internal fun namesIn(text: String): List<String> {
            val nfc = Normalizer.normalize(text, Normalizer.Form.NFC)
            return NAME.findAll(nfc).mapNotNull { match ->
                val startsSentence = nfc.take(match.range.first).trimEnd { it.isWhitespace() || it in OPENING_MARKS }
                    .let { it.isEmpty() || it.last() in SENTENCE_ENDS }
                val all = match.value.split(' ')
                val words = if (startsSentence) all.dropWhile { it.lowercase(Locale.ROOT) in OPENING_WORDS } else all
                // Một từ đứng đầu câu viết hoa theo chính tả, chưa chắc là tên.
                val isPlainOpening = startsSentence && words.size == 1 && all.size == 1
                words.joinToString(" ").takeIf { words.isNotEmpty() && !isPlainOpening }
            }.distinct().toList()
        }

        /**
         * Chuẩn hóa để so chữ.
         *
         * @param text Chữ cần chuẩn hóa.
         * @param fold `true` thì bỏ dấu tiếng Việt.
         * @return Chữ thường, khoảng trắng gộp lại.
         */
        private fun normalize(text: String, fold: Boolean): String {
            val lower = Normalizer.normalize(text, Normalizer.Form.NFC).lowercase(Locale.ROOT).replace(SPACES, " ")
            if (!fold) return lower
            return Normalizer.normalize(lower, Normalizer.Form.NFD).replace(MARKS, "").replace('đ', 'd')
        }

        /**
         * @param text Chữ đã chuẩn hóa.
         * @param word Từ hoặc cụm đã chuẩn hóa.
         * @return `true` khi [word] xuất hiện trọn từ trong [text].
         */
        private fun containsWord(text: String, word: String): Boolean =
            word.isNotBlank() && Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(word) + "(?![\\p{L}\\p{N}])").containsMatchIn(text)

        /**
         * @param text Chữ cần xét.
         * @return `true` khi bắt đầu bằng chữ Hán, vốn viết liền nên không có ranh giới từ.
         */
        private fun isHan(text: String): Boolean = Character.isIdeographic(text.codePointAt(0))

        private val SPACES = Regex("""[\s\p{Z}]+""")
        private val MARKS = Regex("""\p{M}+""")
        private val TOKEN = Regex("""[\p{L}\p{N}]+|\.""")
        private val NAME = Regex("""\p{Lu}[\p{L}\p{N}]*(?: \p{Lu}[\p{L}\p{N}]*)*""")
        private const val OPENING_MARKS = "\"“‘'«「『(-–—"
        private const val SENTENCE_ENDS = ".!?…:\n"

        private val FIRST_MARKS = listOf(
            "lần đầu tiên", "lần đầu", "đầu tiên", "sớm nhất", "xuất hiện khi nào", "xuất hiện từ khi nào",
            "xuất hiện lúc nào", "xuất hiện từ đâu", "xuất hiện ở chương nào"
        )
        private val LATEST_MARKS = listOf(
            "lần cuối cùng", "lần cuối", "gần đây nhất", "gần nhất", "gần đây", "mới nhất", "hiện giờ", "hiện tại",
            "bây giờ", "vừa rồi", "vừa xảy ra", "mới xảy ra"
        )

        /** Từ hỏi và từ nối, không giúp tìm chỗ nào trong truyện. */
        private val STOP_WORDS = setOf(
            "ai", "gì", "nào", "đâu", "sao", "thế", "vì", "tại", "bao", "nhiêu", "mấy", "khi", "lúc", "có", "không",
            "phải", "là", "và", "với", "của", "cho", "về", "ở", "trong", "ngoài", "trên", "dưới", "từ", "đến", "tới",
            "được", "bị", "đã", "đang", "sẽ", "rồi", "chưa", "thì", "mà", "nhưng", "hay", "hoặc", "như", "này", "kia",
            "đó", "ấy", "nọ", "các", "những", "một", "mọi", "cái", "con", "người", "việc", "chuyện", "điều", "chỗ",
            "đoạn", "chương", "truyện", "sách", "xảy", "ra", "vậy", "nhỉ", "hả", "ạ", "à", "nhé", "hãy", "kể", "nói",
            "giải", "thích", "tóm", "tắt", "liệt", "kê", "tìm", "giúp", "tôi", "mình", "bạn", "cùng", "nhau", "quan",
            "hệ", "nhân", "vật", "nhắc", "lại", "vừa", "mới", "nên", "do", "để", "thấy", "biết", "bằng", "theo",
            "hắn", "nàng", "nó", "họ", "gã", "y", "ta"
        )

        /** Từ thường hay đứng đầu câu hỏi ngay trước tên, viết hoa theo chính tả. */
        private val OPENING_WORDS = STOP_WORDS + setOf(
            "gặp", "hỏi", "nghe", "giết", "cứu", "đánh", "yêu", "ghét", "tên", "cảnh", "lần", "trận", "sư", "phụ", "cha",
            "mẹ", "vợ", "chồng", "cuối", "rốt", "nếu", "ngoài"
        )
        private val FOLDED_STOP_WORDS = STOP_WORDS.map { normalize(it, fold = true) }.toSet()
    }
}
