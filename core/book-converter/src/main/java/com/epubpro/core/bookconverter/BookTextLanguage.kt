package com.epubpro.core.bookconverter

/** Đoán ngôn ngữ của sách không khai báo ngôn ngữ (sách quét, file `.txt`) để ghi `dc:language`, giúp TTS chọn giọng. */
object BookTextLanguage {

    /**
     * Đoán ngôn ngữ từ một đoạn văn bản.
     *
     * @param sample Mẫu văn bản trong sách.
     * @return `zh` khi phần lớn là chữ Hán, `vi` khi có chữ cái tiếng Việt (hoặc mẫu quá ngắn), ngược lại `en`.
     */
    fun guess(sample: String): String {
        val letters = sample.count { it.isLetter() }
        if (letters < MIN_LETTERS) return "vi"
        if (sample.count { it in '\u4E00'..'\u9FFF' } * 2 > letters) return "zh"
        val vietnamese = sample.lowercase().count { it in VIETNAMESE_LETTERS }
        return if (vietnamese * VIETNAMESE_RATIO_DIVISOR >= letters) "vi" else "en"
    }

    /** Độ dài mẫu đủ để đoán. */
    const val SAMPLE_CHARS = 2000
    private const val MIN_LETTERS = 50

    /** Có ít nhất 1 chữ cái đặc trưng tiếng Việt trên mỗi 50 chữ cái thì coi là tiếng Việt. */
    private const val VIETNAMESE_RATIO_DIVISOR = 50
    private const val VIETNAMESE_LETTERS =
        "ăâđêôơưàáảãạằắẳẵặầấẩẫậèéẻẽẹềếểễệìíỉĩịòóỏõọồốổỗộờớởỡợùúủũụừứửữựỳýỷỹỵ"
}
