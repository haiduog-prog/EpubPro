package com.epubpro.domain.model

import java.text.Normalizer

/**
 * Đoạn trích quanh một chỗ khớp từ khóa.
 *
 * @property text Chữ trích nguyên văn, không kèm dấu ba chấm.
 * @property matchStart Vị trí bắt đầu phần khớp trong [text].
 */
data class BookTextSnippet(val text: String, val matchStart: Int)

/**
 * Từ khóa tìm trong nội dung sách, so khớp cả cụm từ và không phân biệt chữ hoa chữ thường.
 *
 * Từ khóa gõ không dấu khớp với chữ có dấu ("kiem" ra "Kiếm"). Từ khóa đã gõ dấu thì phải đúng dấu, để người
 * đọc thu hẹp được kết quả. Phép đổi chữ giữ nguyên độ dài nên vị trí tìm được dùng thẳng trên chữ gốc.
 */
class BookTextQuery private constructor(
    private val needle: String,
    private val ignoresAccents: Boolean
) {
    /** Độ dài phần khớp trong chữ gốc. */
    val matchLength: Int get() = needle.length

    /**
     * Tìm mọi chỗ khớp, mỗi chỗ phải bắt đầu ở đầu một từ.
     *
     * @param text Nội dung chương đã qua [normalize].
     * @param limit Số chỗ khớp tối đa cần lấy.
     * @return Vị trí bắt đầu của từng chỗ khớp trong [text], theo thứ tự.
     */
    fun findIn(text: String, limit: Int = Int.MAX_VALUE): List<Int> {
        val haystack = fold(text, ignoresAccents)
        val matches = mutableListOf<Int>()
        var from = 0
        while (matches.size < limit) {
            val at = haystack.indexOf(needle, from)
            if (at < 0) break
            if (isWordStart(haystack, at)) {
                matches += at
                from = at + needle.length
            } else {
                from = at + 1
            }
        }
        return matches
    }

    /**
     * Cắt một đoạn trích quanh chỗ khớp, không cắt đôi từ.
     *
     * @param text Nội dung chương đã qua [normalize].
     * @param start Vị trí chỗ khớp do [findIn] trả về.
     * @return Đoạn trích kèm vị trí phần khớp bên trong.
     */
    fun snippetAt(text: String, start: Int): BookTextSnippet {
        val matchEnd = (start + needle.length).coerceAtMost(text.length)
        var from = (start - SNIPPET_BEFORE).coerceAtLeast(0)
        if (from > 0) from = text.indexOf(' ', from).takeIf { it in 0 until start }?.plus(1) ?: from
        var to = (matchEnd + SNIPPET_AFTER).coerceAtMost(text.length)
        if (to < text.length) to = text.lastIndexOf(' ', to).takeIf { it > matchEnd } ?: to
        return BookTextSnippet(text = text.substring(from, to), matchStart = start - from)
    }

    companion object {
        /** Từ khóa ngắn hơn mức này khớp gần như mọi câu nên không tìm. */
        const val MIN_LENGTH = 2

        private const val SNIPPET_BEFORE = 45
        private const val SNIPPET_AFTER = 90

        /** Hết khối Latin Extended Additional, nơi chứa các chữ tiếng Việt có dấu thanh. */
        private const val FOLD_TABLE_SIZE = 0x1F00
        private val WHITESPACE = Regex("\\s+")

        private val lowerCaseTable = CharArray(FOLD_TABLE_SIZE) { it.toChar().lowercaseChar() }
        private val baseLetterTable = CharArray(FOLD_TABLE_SIZE) { code -> baseLetterOf(lowerCaseTable[code]) }

        /**
         * Tạo từ khóa từ chữ người đọc gõ.
         *
         * @param raw Chữ gõ trong ô tìm kiếm.
         * @return Từ khóa, hoặc `null` nếu ngắn hơn [MIN_LENGTH].
         */
        fun of(raw: String): BookTextQuery? {
            val text = fold(normalize(raw).replace(WHITESPACE, " ").trim(), ignoresAccents = false)
            if (text.length < MIN_LENGTH) return null
            val plain = fold(text, ignoresAccents = true)
            return BookTextQuery(needle = text, ignoresAccents = plain == text)
        }

        /**
         * Đưa chữ về dạng NFC để dấu tiếng Việt nằm chung một ký tự với chữ cái.
         *
         * @param text Chữ gốc.
         * @return Chữ dạng NFC; trả lại chính [text] nếu đã đúng dạng.
         */
        fun normalize(text: String): String =
            if (Normalizer.isNormalized(text, Normalizer.Form.NFC)) text
            else Normalizer.normalize(text, Normalizer.Form.NFC)

        /**
         * Đổi chữ để so khớp, mỗi ký tự ra đúng một ký tự.
         *
         * @param text Chữ dạng NFC.
         * @param ignoresAccents `true` để bỏ cả dấu, `false` để chỉ đổi sang chữ thường.
         * @return Chuỗi cùng độ dài với [text].
         */
        private fun fold(text: String, ignoresAccents: Boolean): String {
            val table = if (ignoresAccents) baseLetterTable else lowerCaseTable
            val folded = CharArray(text.length) { index ->
                val char = text[index]
                if (char.code < FOLD_TABLE_SIZE) table[char.code] else char
            }
            return String(folded)
        }

        /**
         * Lấy chữ cái gốc của một chữ có dấu.
         *
         * @param char Chữ thường.
         * @return Chữ cái không dấu, hoặc chính [char] nếu không tách được dấu.
         */
        private fun baseLetterOf(char: Char): Char {
            if (char == 'đ') return 'd'
            if (char.code < 0x80) return char
            val decomposed = Normalizer.normalize(char.toString(), Normalizer.Form.NFD)
            val onlyMarksFollow = decomposed.drop(1).all { it.category == CharCategory.NON_SPACING_MARK }
            return if (decomposed.length > 1 && onlyMarksFollow) decomposed[0] else char
        }

        /**
         * Kiểm tra vị trí có phải đầu một từ. Chữ Hán viết liền nên vị trí nào cũng tính.
         *
         * @param text Chữ đang tìm.
         * @param index Vị trí cần kiểm tra.
         * @return `true` nếu trước [index] không phải chữ hoặc số.
         */
        private fun isWordStart(text: String, index: Int): Boolean =
            index == 0 || !text[index - 1].isLetterOrDigit() || Character.isIdeographic(text[index].code)
    }
}
