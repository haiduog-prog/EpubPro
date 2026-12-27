package com.epubpro.domain.model

import java.security.MessageDigest
import java.text.Normalizer
import kotlin.math.abs

/**
 * Dấu vết của một câu, để máy khác tìm lại đúng câu dù số đoạn đã lệch (bản online và file EPUB chia đoạn khác nhau,
 * chương vừa được sửa). Chỉ là mã băm nên không chứa chữ của truyện.
 */
object SentenceKey {
    /** Số chữ cái, chữ số tính từ đầu câu; câu ngắn thì lấy tiếp sang câu sau để không trùng với câu khác. */
    private const val KEY_LETTERS = 40
    private const val KEY_BYTES = 8

    /**
     * Tính dấu vết của một câu.
     *
     * @param sentences Các câu của chương theo thứ tự đọc.
     * @param index Vị trí câu.
     * @return Dấu vết, hoặc `null` khi từ đó tới hết chương không có chữ nào.
     */
    fun of(sentences: List<String>, index: Int): String? {
        if (index !in sentences.indices) return null
        val letters = StringBuilder(KEY_LETTERS)
        for (position in index until sentences.size) {
            Normalizer.normalize(sentences[position], Normalizer.Form.NFC).forEach { char ->
                if (char.isLetterOrDigit() && letters.length < KEY_LETTERS) letters.append(char.lowercaseChar())
            }
            if (letters.length >= KEY_LETTERS) break
        }
        if (letters.isEmpty()) return null
        return MessageDigest.getInstance("SHA-256").digest(letters.toString().toByteArray())
            .take(KEY_BYTES).joinToString("") { "%02x".format(it) }
    }

    /**
     * Tìm câu mang dấu vết.
     *
     * @param sentences Các câu của chương theo thứ tự đọc.
     * @param key Dấu vết cần tìm.
     * @param near Vị trí dự đoán; có nhiều câu giống nhau thì lấy câu gần đó nhất.
     * @return Vị trí câu, hoặc `null` khi không có.
     */
    fun find(sentences: List<String>, key: String, near: Int): Int? {
        if (of(sentences, near) == key) return near
        return sentences.indices.filter { of(sentences, it) == key }.minByOrNull { abs(it - near) }
    }
}
