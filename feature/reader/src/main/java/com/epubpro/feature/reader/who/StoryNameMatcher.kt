package com.epubpro.feature.reader.who

import java.text.Normalizer

/**
 * Khớp một tên người đọc bôi đen với chữ truyện: trọn từ, phân biệt hoa thường, khoảng trắng linh hoạt.
 *
 * @property name Tên đã chuẩn hóa.
 */
internal class StoryNameMatcher private constructor(val name: String, private val pattern: Regex) {

    /**
     * Kiểm tra chữ có nhắc tới tên không.
     *
     * @param text Chữ truyện cần xét.
     * @return `true` nếu tên xuất hiện trọn từ.
     */
    fun isIn(text: String): Boolean = pattern.containsMatchIn(Normalizer.normalize(text, Normalizer.Form.NFC))

    companion object {
        private const val MAX_NAME_LENGTH = 40
        private const val WORD_CHARACTER = """[\p{L}\p{M}\p{N}]"""
        private val SPACES = Regex("""[\s\p{Z}]+""")
        private val LETTER = Regex("""\p{L}""")
        private val OUTER_MARKS = Regex("""^[^\p{L}\p{M}\p{N}]+|[^\p{L}\p{M}\p{N}]+$""")

        /**
         * Tạo bộ khớp từ chữ được bôi đen: chuẩn hóa NFC, gộp khoảng trắng, bỏ dấu câu và ngoặc ở hai đầu.
         *
         * @param selected Chữ được bôi đen.
         * @return Bộ khớp, hoặc `null` khi chữ không có chữ cái, trải nhiều đoạn hay dài quá 40 ký tự.
         */
        fun from(selected: String): StoryNameMatcher? {
            if ('\n' in selected.trim()) return null
            val name = Normalizer.normalize(selected, Normalizer.Form.NFC)
                .replace(SPACES, " ")
                .replace(OUTER_MARKS, "")
            if (name.length > MAX_NAME_LENGTH || !LETTER.containsMatchIn(name)) return null
            val body = name.split(' ').joinToString("""[\s\p{Z}]+""") { Regex.escape(it) }
            // Chữ Hán viết liền nhau nên không có ranh giới từ để đòi.
            val before = if (isHan(name.codePointAt(0))) "" else "(?<!$WORD_CHARACTER)"
            val after = if (isHan(name.codePointBefore(name.length))) "" else "(?!$WORD_CHARACTER)"
            return StoryNameMatcher(name, Regex(before + body + after))
        }

        /**
         * @param codePoint Mã ký tự.
         * @return `true` nếu là chữ Hán.
         */
        private fun isHan(codePoint: Int): Boolean =
            Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN
    }
}
