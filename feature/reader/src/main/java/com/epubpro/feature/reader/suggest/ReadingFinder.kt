package com.epubpro.feature.reader.suggest

import com.epubpro.core.reader.filter.ContentSanitizer
import com.epubpro.core.storage.DismissedSuggestion
import com.epubpro.domain.model.ContentFilterPreferences
import java.text.Normalizer
import java.util.Locale

/** Vì sao một từ được gợi ý chỉnh cách đọc. */
enum class ReadingKind { ABBREVIATION, UPPERCASE_WORD, SLANG, UNKNOWN, HAN }

/**
 * Một từ giọng đọc có thể phát âm sai.
 *
 * @property word Từ như gặp trong truyện.
 * @property pattern Mẫu của quy tắc phát âm: chữ nguyên văn hoặc Regex.
 * @property isRegex `true` nếu [pattern] là Regex.
 * @property reading Cách đọc gợi ý; rỗng khi người đọc phải tự điền.
 * @property example Câu chứa từ trong phần đã đọc; `null` khi từ chỉ có ở phần chưa đọc.
 * @property chapterCount Số chương đã quét có từ này.
 * @property occurrences Số lần gặp.
 * @property kind Dấu hiệu nhận ra.
 */
data class ReadingSuggestion(
    val word: String,
    val pattern: String,
    val isRegex: Boolean,
    val reading: String,
    val example: String?,
    val chapterCount: Int,
    val occurrences: Int,
    val kind: ReadingKind
) {
    /** Khóa duy nhất trong danh sách gợi ý. */
    val key: String get() = "$isRegex:$pattern"

    /**
     * Chuỗi thay thế sẽ lưu vào quy tắc. Mẫu Regex (cấp độ) nuốt cả khoảng trắng trước số nên phải thêm lại.
     *
     * @param input Cách đọc người đọc duyệt.
     * @return Chuỗi thay thế.
     */
    fun replacementFor(input: String): String = if (isRegex) input.trim() + " " else input.trim()

    /**
     * Câu đọc thử: câu ví dụ đã thay bằng cách đọc đang nhập, không có ví dụ thì chỉ đọc cách đọc.
     *
     * @param input Cách đọc đang nhập.
     * @return Câu đưa cho giọng đọc.
     */
    fun previewText(input: String): String {
        val sentence = example ?: return input.trim()
        val rule = readingRule(this, replacementFor(input))
        return ContentSanitizer.sanitize(sentence, ContentFilterPreferences(true, listOf(rule)))
    }
}

/**
 * Tìm từ giọng đọc hay phát âm sai: viết tắt trong game, từ tiếng Anh viết hoa, chữ mạng, chữ Hán.
 *
 * Nạp từng chương bằng [addChapter]. Chỉ gợi ý, người đọc duyệt. Không dùng chung giữa nhiều luồng.
 *
 * @param filterPreferences Quy tắc hiện có; từ đã được quy tắc phát âm đổi thì không gợi ý.
 * @param dismissed Gợi ý người đọc đã bỏ qua của sách này.
 * @param bookId Sách đang quét, để tính cả quy tắc phát âm riêng của sách.
 */
class ReadingFinder(
    filterPreferences: ContentFilterPreferences,
    dismissed: List<DismissedSuggestion> = emptyList(),
    bookId: String? = null
) {
    private val displayRules = filterPreferences.forDisplay()
    private val speechRules = filterPreferences.forSpeech(bookId)
    private val dismissedKeys = dismissed.filter { it.isReading }.mapTo(HashSet()) { "${it.isRegex}:${it.pattern}" }
    private val groups = LinkedHashMap<String, Group>()

    /** Từ viết thường không phải âm tiết Việt đã gặp, để nhận ra từ tiếng Anh viết hoa. */
    private val lowercaseWords = HashSet<String>()
    private var chapters = 0

    /** `true` khi phần đã đọc có chữ Hán, tức là cần từ điển để gợi ý cách đọc. */
    var hasHan = false
        private set

    /**
     * Xét các đoạn của một chương.
     *
     * @param paragraphs Chữ từng đoạn như `TtsTextParser.paragraphTexts` trả về.
     * @param readCount Số đoạn đầu chương người đọc đã đọc; `0` là chưa đọc.
     */
    fun addChapter(paragraphs: List<String>, readCount: Int) {
        chapters++
        paragraphs.forEachIndexed { index, paragraph ->
            val text = ContentSanitizer.sanitize(paragraph, displayRules).replace(WHITESPACE, " ").trim()
            if (text.isNotEmpty()) addParagraph(text, isRead = index < readCount)
        }
    }

    /**
     * Gom các từ đã gặp thành gợi ý.
     *
     * @param hanReading Cách đọc Hán Việt của một chuỗi chữ Hán; `null` khi không tra được.
     * @return Gợi ý gặp ở nhiều chương nhất đứng trước, tối đa [MAX_SUGGESTIONS].
     */
    fun suggestions(hanReading: (String) -> String? = { null }): List<ReadingSuggestion> = groups.values
        .mapNotNull { it.toSuggestion(hanReading) }
        .filter { it.key !in dismissedKeys && (it.isRegex || !isHandled(it.pattern)) }
        .sortedWith(compareByDescending<ReadingSuggestion> { it.chapterCount }.thenByDescending { it.occurrences })
        .take(MAX_SUGGESTIONS)

    /**
     * Xét một đoạn đã qua quy tắc hiển thị.
     *
     * @param text Chữ của đoạn.
     * @param isRead Người đọc đã đọc tới đoạn này.
     */
    private fun addParagraph(text: String, isRead: Boolean) {
        var letters = 0
        var han = 0
        var upper = 0
        var lower = 0
        var offset = 0
        while (offset < text.length) {
            val code = text.codePointAt(offset)
            if (Character.isLetter(code)) letters++
            if (Character.isIdeographic(code)) han++
            if (Character.isUpperCase(code)) upper++
            if (Character.isLowerCase(code)) lower++
            offset += Character.charCount(code)
        }
        // Đoạn phần lớn là chữ Hán: sách chưa convert.
        if (han * 2 > letters) return
        val isShouting = upper > lower
        val links = LINK.findAll(text).map { it.range }.toList()

        LEVEL.findAll(text).forEach { match ->
            if (links.any { match.range.first in it } || isHandled(match.value.trimEnd() + "1")) return@forEach
            group("true:$LEVEL_PATTERN") {
                Group(LEVEL_WORD, LEVEL_PATTERN, true, LEVEL_READING, ReadingKind.ABBREVIATION)
            }.count(text, match.range, isRead)
        }

        WORD.findAll(text).forEach { match ->
            val token = match.value
            val range = match.range
            if (links.any { range.first in it }) return@forEach
            val isUpper = token.any(Char::isUpperCase) && token.none(Char::isLowerCase)
            // Chữ mạng đứng đầu câu: "Ko biết", "Đc rồi".
            val isSentenceSlang = token.length > 1 && token[0].isUpperCase() && !isUpper
            val known = DICTIONARY[token] ?: if (isSentenceSlang) DICTIONARY[token.replaceFirstChar(Char::lowercase)] else null
            if (isUpper && (isShouting || token == "TP" || touchesDot(text, range))) return@forEach
            val key = "false:$token"
            when {
                known != null -> {
                    val kind = if (token.drop(1).any(Char::isUpperCase)) ReadingKind.ABBREVIATION else ReadingKind.SLANG
                    group(key) { Group(token, token, false, known, kind) }.count(text, range, isRead)
                }
                isHan(token) -> if (isRead && token.codePointCount(0, token.length) <= MAX_HAN_LENGTH) {
                    hasHan = true
                    group(key) { Group(token, token, false, "", ReadingKind.HAN) }.count(text, range, true)
                }
                LATIN_UPPER.matches(token) -> {
                    if (token in SPOKEN_WELL || ROMAN.matches(token)) return@forEach
                    val isEnglish = token in ENGLISH_WORDS
                    if (!isEnglish && isVietnameseSyllable(token)) return@forEach
                    val kind = if (isEnglish) ReadingKind.UPPERCASE_WORD else ReadingKind.UNKNOWN
                    group(key) { Group(token, token, false, "", kind) }.count(text, range, isRead)
                }
                LATIN_LOWER.matches(token) && !isVietnameseSyllable(token) -> lowercaseWords += token
            }
        }
    }

    /**
     * Lấy nhóm theo khóa, chưa có thì tạo.
     *
     * @param key Khóa gợi ý.
     * @param create Tạo nhóm mới.
     * @return Nhóm của khóa.
     */
    private fun group(key: String, create: () -> Group): Group = groups.getOrPut(key, create)

    /**
     * Cho biết quy tắc phát âm đang chạy đã đổi chữ này.
     *
     * @param sample Chữ thử.
     * @return `true` khi không cần gợi ý nữa.
     */
    private fun isHandled(sample: String): Boolean = ContentSanitizer.sanitize(sample, speechRules) != sample

    /**
     * Các lần gặp của một từ.
     *
     * @property word Từ hiển thị.
     * @property pattern Mẫu quy tắc.
     * @property isRegex Mẫu là Regex.
     * @property reading Cách đọc trong từ điển; rỗng khi chưa biết.
     * @property kind Loại nhận ra lúc quét.
     */
    private inner class Group(
        private val word: String,
        private val pattern: String,
        private val isRegex: Boolean,
        private val reading: String,
        private val kind: ReadingKind
    ) {
        private val all = Tally()
        private val read = Tally()
        private var example: String? = null

        /**
         * Đếm thêm một lần gặp. Câu ví dụ chỉ lấy từ phần đã đọc để không lộ truyện.
         *
         * @param text Chữ của đoạn.
         * @param range Vị trí từ trong đoạn.
         * @param isRead Đoạn đã đọc.
         */
        fun count(text: String, range: IntRange, isRead: Boolean) {
            all.add(chapters)
            if (!isRead) return
            read.add(chapters)
            if (example == null) example = sentenceAround(text, range.first, range.last + 1)
        }

        /**
         * Chuyển nhóm thành gợi ý. Từ hoa lạ và chữ Hán chỉ tính trong phần đã đọc; từ hoa lạ mà sách cũng viết
         * thường là từ tiếng Anh.
         *
         * @param hanReading Cách đọc Hán Việt của một chuỗi chữ Hán.
         * @return Gợi ý, hoặc `null` khi chưa đủ số lần gặp.
         */
        fun toSuggestion(hanReading: (String) -> String?): ReadingSuggestion? {
            var finalKind = kind
            var finalReading = reading
            if (kind == ReadingKind.UPPERCASE_WORD ||
                kind == ReadingKind.UNKNOWN && word.lowercase(Locale.ROOT) in lowercaseWords
            ) {
                finalKind = ReadingKind.UPPERCASE_WORD
                finalReading = word.lowercase(Locale.ROOT)
            }
            if (finalKind == ReadingKind.UNKNOWN &&
                (word.length > MAX_UNKNOWN_LENGTH || read.occurrences < MIN_UNKNOWN_OCCURRENCES)
            ) {
                return null
            }
            if (finalKind == ReadingKind.HAN) finalReading = hanReading(word)?.lowercase(VIETNAMESE).orEmpty()
            val tally = if (finalKind == ReadingKind.UNKNOWN || finalKind == ReadingKind.HAN) read else all
            return ReadingSuggestion(
                word = word,
                pattern = pattern,
                isRegex = isRegex,
                reading = finalReading,
                example = example,
                chapterCount = tally.chapterCount,
                occurrences = tally.occurrences,
                kind = finalKind
            )
        }
    }

    /** Đếm số lần gặp và số chương. */
    private class Tally {
        var occurrences = 0
        var chapterCount = 0
        private var lastChapter = 0

        /**
         * Đếm thêm một lần.
         *
         * @param chapter Số thứ tự chương đang quét.
         */
        fun add(chapter: Int) {
            occurrences++
            if (lastChapter != chapter) {
                lastChapter = chapter
                chapterCount++
            }
        }
    }

    private companion object {
        const val MAX_SUGGESTIONS = 50
        const val MAX_EXAMPLE_LENGTH = 160
        const val MAX_HAN_LENGTH = 6
        const val MAX_UNKNOWN_LENGTH = 6
        const val MIN_UNKNOWN_OCCURRENCES = 3
        const val LEVEL_PATTERN = """\b[Ll][Vv]\.?\s*(?=\d)"""
        const val LEVEL_WORD = "Lv"
        const val LEVEL_READING = "cấp "
        const val SENTENCE_END = ".!?…"

        val VIETNAMESE = Locale("vi")
        val WHITESPACE = Regex("""[\s\p{Z}\u200B\uFEFF]+""")
        val LEVEL = Regex(LEVEL_PATTERN)

        /** Cùng lớp ký tự với ranh giới từ của `ContentSanitizer`, nên đếm đúng chỗ quy tắc sẽ khớp. */
        val WORD = Regex("""[\p{L}\p{M}\p{N}_]+""")
        val LATIN_UPPER = Regex("[A-Z]{2,}")
        val LATIN_LOWER = Regex("[a-z]{2,}")
        val ROMAN = Regex("""(?=[MDCLXVI])M{0,4}(CM|CD|D?C{0,3})(XC|XL|L?X{0,3})(IX|IV|V?I{0,3})""")
        val VIETNAMESE_SYLLABLE = Regex(
            "(ngh|ng|nh|ch|gh|gi|kh|ph|th|tr|qu|[bcdđghklmnprstvx])?[aeiouy]{1,3}(ch|ng|nh|[cmnpt])?"
        )
        val COMBINING_MARKS = Regex("""\p{M}+""")
        val LINK = Regex(
            """(?:https?://|www\.)\S+|[\w.+-]+@[\w-]+(?:\.[\w-]+)+""" +
                """|(?:[A-Za-z0-9-]+\.)+(?:com|net|vn|org|info|xyz|me|io|cc)(?![\p{L}\p{N}])(?:/\S*)?""",
            RegexOption.IGNORE_CASE
        )

        /** Giọng đọc phát âm ổn, không gợi ý. */
        val SPOKEN_WELL = setOf(
            "AI", "HP", "CEO", "FBI", "CIA", "ID", "IT", "TV", "MC", "GM", "USB", "GPS", "CD", "SSS", "SS", "S"
        )

        val ENGLISH_WORDS = setOf(
            "BOSS", "SKILL", "BUFF", "DEBUFF", "LAG", "BUG", "START", "STOP", "WARNING", "SYSTEM", "LEVEL", "OVER",
            "YES", "GAME", "QUEST", "ITEM", "SHOP", "COMBO", "RANK", "SERVER", "ONLINE", "OFFLINE", "LOADING",
            "ERROR", "MISS", "CRITICAL", "HERO", "TEAM", "FULL"
        )

        /** Mọi khóa phân biệt hoa thường; cách đọc viết bằng âm tiết Việt để giọng nào cũng đọc được. */
        val DICTIONARY = mapOf(
            "MP" to "em pi", "EXP" to "i ích pi", "XP" to "ích pi", "NPC" to "en pi xi", "PK" to "pi cây",
            "PVP" to "pi vi pi", "PvP" to "pi vi pi", "PVE" to "pi vi i", "PvE" to "pi vi i",
            "AOE" to "ây ô i", "AoE" to "ây ô i", "ATK" to "tấn công", "DEF" to "phòng thủ", "STR" to "sức mạnh",
            "AGI" to "nhanh nhẹn", "INT" to "trí lực", "VIT" to "thể lực", "LUK" to "may mắn",
            "DMG" to "sát thương", "dmg" to "sát thương", "SP" to "ét pi", "CP" to "xi pi", "RPG" to "a pi gi",
            "MMORPG" to "em em ô a pi gi", "OK" to "ô kê", "QQ" to "kiu kiu", "KO" to "cây ô",
            "ko" to "không", "k0" to "không", "j" to "gì", "đc" to "được", "dc" to "được", "vs" to "với", "VS" to "với",
            "mn" to "mọi người", "ntn" to "như thế nào", "cx" to "cũng"
        )

        /**
         * Cho biết từ (bỏ dấu) có dạng một âm tiết tiếng Việt.
         *
         * @param token Từ cần xét.
         * @return `true` khi có dạng âm tiết Việt.
         */
        fun isVietnameseSyllable(token: String): Boolean {
            val plain = Normalizer.normalize(token.lowercase(Locale.ROOT), Normalizer.Form.NFD)
                .replace(COMBINING_MARKS, "")
            return VIETNAMESE_SYLLABLE.matches(plain)
        }

        /**
         * Cho biết từ chỉ gồm chữ Hán.
         *
         * @param token Từ cần xét.
         * @return `true` khi mọi ký tự là chữ Hán.
         */
        fun isHan(token: String): Boolean {
            var offset = 0
            while (offset < token.length) {
                val code = token.codePointAt(offset)
                if (!Character.isIdeographic(code)) return false
                offset += Character.charCount(code)
            }
            return true
        }

        /**
         * Cho biết từ dính dấu chấm với chữ khác, như `TP.HCM`.
         *
         * @param text Chữ của đoạn.
         * @param range Vị trí từ.
         * @return `true` khi một bên là dấu chấm rồi tới chữ.
         */
        fun touchesDot(text: String, range: IntRange): Boolean =
            text.getOrNull(range.last + 1) == '.' && text.getOrNull(range.last + 2)?.isLetter() == true ||
                text.getOrNull(range.first - 1) == '.' && text.getOrNull(range.first - 2)?.isLetter() == true

        /**
         * Lấy câu chứa đoạn chữ `[start, end)`, dài quá thì cắt quanh từ.
         *
         * @param text Chữ của đoạn đã gộp khoảng trắng.
         * @param start Vị trí đầu của từ.
         * @param end Vị trí ngay sau từ.
         * @return Câu dài tối đa [MAX_EXAMPLE_LENGTH] ký tự.
         */
        fun sentenceAround(text: String, start: Int, end: Int): String {
            fun isBoundary(index: Int) =
                text[index] in SENTENCE_END && (index == text.lastIndex || text[index + 1] == ' ')
            val from = (start - 1 downTo 0).firstOrNull(::isBoundary)?.plus(1) ?: 0
            val to = (end until text.length).firstOrNull(::isBoundary)?.plus(1) ?: text.length
            val sentence = text.substring(from, to).trim()
            if (sentence.length <= MAX_EXAMPLE_LENGTH) return sentence

            val room = MAX_EXAMPLE_LENGTH - 2
            var right = minOf(to, maxOf(from, start - (room - (end - start)) / 2) + room)
            var left = maxOf(from, right - room)
            // Cắt ở khoảng trắng để không xén giữa chữ.
            if (left > from) text.indexOf(' ', left).takeIf { it in left until start }?.let { left = it + 1 }
            if (right < to) text.lastIndexOf(' ', right).takeIf { it >= end }?.let { right = it }
            val head = if (left > from) "…" else ""
            val tail = if (right < to) "…" else ""
            return head + text.substring(left, right).trim() + tail
        }
    }
}
