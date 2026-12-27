package com.epubpro.feature.reader.check

import java.text.Normalizer
import java.util.Locale

/**
 * Số chương đọc được từ tên chương, theo cùng quy tắc với phần soát chương của máy chủ
 * (`app/modules/reader/chapter_audit.py`). Số viết bằng chữ ("Chương Một") không được nhận ra.
 */
internal object ChapterNumbers {
    // Các mẫu dưới đây chạy trên chữ đã qua [fold]: chữ thường, không dấu.
    private val CHAPTER =
        Regex("""(?<![a-z0-9])(?:chuong|chapter|chap|ch|hoi|tiet)(?![a-z])\.?\s*[:\-]?\s*0*(\d{1,6})(?!\d)""")
    private val CHAPTER_HAN = Regex("""第\s*0*(\d{1,6})\s*[章回节節]""")
    private val LEADING_NUMBER = Regex("""^[^\w]*0*(\d{1,6})\s*([:.\-–—])""")
    private val VOLUME = Regex("""(?<![a-z0-9])(?:quyen|tap|volume|vol|book)(?![a-z])\.?\s*[:\-]?\s*0*(\d{1,4})(?!\d)""")
    private val VOLUME_HAN = Regex("""第?\s*0*(\d{1,4})\s*卷""")

    // Xét trên chữ còn dấu để "thượng/hạ" không khớp nhầm "thương"/"Hà".
    private val PART_ACCENTED = listOf(
        Regex("""[(\[]\s*(?:thượng|trung|hạ|\d{1,2}(?:\s*/\s*\d{1,2})?|phần\s*\d+|part\s*\d+)\s*[)\]]"""),
        Regex("""(?<![\p{L}\p{N}])(?:phần|part)\s*\d+"""),
        Regex("""\d\s*[-–:,]?\s*(?:thượng|trung|hạ)\s*$""")
    )
    private val PART_AFTER_NUMBER = listOf(
        Regex("""^\.\d"""),
        Regex("""^[-–_]\d{1,2}(?!\d)"""),
        Regex("""^\s*[-–_]\s*\d{1,2}\s*(?:/\s*\d{1,2})?\s*$"""),
        Regex("""^\s*\d{1,2}\s*/\s*\d{1,2}\s*$"""),
        Regex("""^[a-d](?![a-z])""")
    )
    private val SIDE_STORY = Regex("""(?<![a-z])(?:ngoai truyen|phien ngoai|side story|extra)(?![a-z])|番外""")
    private val NOTICE = Regex(
        """(?<![a-z])(?:loi tac gia|tac gia noi|loi noi dau|loi bat|loi ket|loi cuoi|hau ky|thong bao|xin nghi|gioi thieu|""" +
            """muc luc|cam nghi|van an|ban quyen|bia sach|trang bia|bia|cover|toc|information)(?![a-z])|作者|公告|请假|上架"""
    )
    private val MARKS = Regex("""\p{M}+""")

    /**
     * Bỏ dấu và viết thường để so chữ.
     *
     * @param text Chữ gốc.
     * @return Chữ thường không dấu.
     */
    fun fold(text: String): String = Normalizer
        .normalize(text.replace('đ', 'd').replace('Đ', 'D').lowercase(Locale.ROOT), Normalizer.Form.NFKD)
        .replace(MARKS, "")

    /**
     * Lấy số chương.
     *
     * @param title Tên chương.
     * @param opening Những chữ đầu của nội dung, dùng khi tên không có số.
     * @param position Thứ tự trong mục lục tính từ 1, để không nhầm số thứ tự ("1. Thông tin chung") là số chương.
     * @return Số chương, `null` khi không có hoặc là ngoại truyện.
     */
    fun numberOf(title: String, opening: String, position: Int): Int? {
        val folded = fold(title)
        if (SIDE_STORY.containsMatchIn(folded)) return null
        marked(folded)?.let { return it.groupValues[1].toInt() }
        LEADING_NUMBER.find(folded)?.let { match ->
            val number = match.groupValues[1].toInt()
            return number.takeUnless { it == position && match.groupValues[2] in ".:" }
        }
        // Chỉ nhận số đứng ngay đầu nội dung; "chương 12" nằm giữa câu là chữ truyện.
        return marked(fold(opening))?.takeIf { it.range.first <= MAX_OPENING_OFFSET }?.groupValues?.get(1)?.toInt()
    }

    /**
     * Lấy số quyển, chỉ khi đứng trước số chương hoặc mở đầu tên.
     *
     * @param title Tên chương.
     * @return Số quyển hoặc `null`.
     */
    fun volumeOf(title: String): Int? {
        val folded = fold(title)
        val match = VOLUME.find(folded) ?: VOLUME_HAN.find(folded) ?: return null
        val chapter = marked(folded)
        val isVolume = if (chapter != null) {
            match.range.first < chapter.range.first
        } else {
            folded.take(match.range.first).none { it.isLetterOrDigit() }
        }
        return match.groupValues[1].toInt().takeIf { isVolume }
    }

    /**
     * @param title Tên chương.
     * @return `true` khi chương là một phần của chương chia nhỏ, nên trùng số là đúng.
     */
    fun isPart(title: String): Boolean {
        val accented = Normalizer.normalize(title.lowercase(Locale.ROOT), Normalizer.Form.NFC)
        if (PART_ACCENTED.any { it.containsMatchIn(accented) }) return true
        val folded = fold(title)
        val rest = marked(folded)?.let { folded.substring(it.range.last + 1) } ?: return false
        return PART_AFTER_NUMBER.any { it.containsMatchIn(rest) }
    }

    /**
     * @param title Tên chương.
     * @return `true` khi là ngoại truyện, lời tác giả, thông báo, bìa… vốn hay ngắn hoặc không có số.
     */
    fun isSpecial(title: String): Boolean {
        val folded = fold(title)
        return SIDE_STORY.containsMatchIn(folded) || NOTICE.containsMatchIn(folded)
    }

    /**
     * Tìm chỗ ghi số chương.
     *
     * @param folded Chữ đã qua [fold].
     * @return Chỗ khớp hoặc `null`.
     */
    private fun marked(folded: String): MatchResult? = CHAPTER.find(folded) ?: CHAPTER_HAN.find(folded)

    /** Số chương trong nội dung phải nằm trong chừng này ký tự đầu. */
    private const val MAX_OPENING_OFFSET = 12
}
