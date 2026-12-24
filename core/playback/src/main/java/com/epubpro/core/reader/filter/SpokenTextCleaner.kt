package com.epubpro.core.reader.filter

/**
 * Bỏ những thứ để nhìn chứ không để nghe trước khi đưa chữ cho máy đọc.
 *
 * Giọng hệ thống đọc tên của ký hiệu trang trí ("dấu sao dấu sao"), còn giọng Piper không tạo được âm thanh cho
 * dòng chỉ có ký hiệu và báo lỗi. Chữ hiển thị cho người dùng không đi qua đây.
 */
internal object SpokenTextCleaner {

    /**
     * Dọn chữ của một đoạn.
     *
     * @param text Chữ của đoạn sau khi áp bộ lọc của người dùng.
     * @return Chữ để đọc, hoặc chuỗi rỗng khi đoạn không có gì để đọc (`***`, `———`, chỉ có đường link...).
     */
    fun clean(text: String): String {
        val spoken = text
            .replace(INVISIBLE, "")
            .replace(LINK, " ")
            .replace(NUMBER_RANGE, "-")
            .replace(LABEL_END, ", ")
            .replace(SYMBOL, " ")
            .replace(DASHES, " — ")
            .replace(DOTS, "...")
            .replace(ELLIPSES, "…")
            .replace(SHOUTING) { if ('?' in it.value) "?" else "!" }
            .replace(WHITESPACE, " ")
            .trim()
        return if (SPEAKABLE.containsMatchIn(spoken)) spoken else ""
    }

    private val SPEAKABLE = Regex("""[\p{L}\p{N}]""")

    /** Dấu ngắt từ mềm, ký tự rộng 0, ký tự đổi hướng chữ, biến thể và màu da của emoji. */
    private val INVISIBLE =
        Regex("""[\u00AD\u200B-\u200F\u202A-\u202E\u2060\uFE0E\uFE0F\uFEFF\x{1F3FB}-\x{1F3FF}]""")
    private val LINK = Regex("""(?:https?://|www\.)\S+""", RegexOption.IGNORE_CASE)

    /** "3~5 ngày": dấu ngã giữa hai số là khoảng, không phải trang trí. */
    private val NUMBER_RANGE = Regex("""(?<=\d)\s*[~～]\s*(?=\d)""")

    /** "【Hệ thống】Chào": cần một nhịp nghỉ giữa nhãn và lời. */
    private val LABEL_END = Regex("""(?<=[\p{L}\p{N}])[】〗](?=\s*[\p{L}\p{N}])""")

    /** Hình trang trí và emoji, trừ các ký hiệu có cách đọc như độ C. */
    private val SYMBOL = Regex("""(?![°℃℉№])\p{So}|[*_~～|^`※【】〖〗「」『』《》〈〉]|[=#]{2,}""")
    private val DASHES = Regex("""[-–—―─━]{2,}""")
    private val DOTS = Regex("""\.{4,}""")
    private val ELLIPSES = Regex("""…{2,}""")
    private val SHOUTING = Regex("""[!?]{2,}""")
    private val WHITESPACE = Regex("""[\s\p{Z}]+""")
}
