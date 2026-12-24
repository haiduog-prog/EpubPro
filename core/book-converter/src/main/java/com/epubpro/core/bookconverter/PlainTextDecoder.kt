package com.epubpro.core.bookconverter

import java.io.File
import java.nio.charset.Charset
import java.text.Normalizer

/**
 * Đoán bảng mã và đọc file `.txt` thành từng dòng sạch.
 *
 * File truyện chữ trên mạng không ghi bảng mã: phần lớn là UTF-8, file cũ là Windows-1258 (tiếng Việt), file "Unicode"
 * của Notepad là UTF-16, còn bản gốc tiếng Trung thường là GBK/GB18030. Đoán sai thì cả cuốn thành ký tự lạ.
 */
internal object PlainTextDecoder {

    /**
     * Đọc mọi dòng của file, bỏ ký tự ẩn và chuẩn hóa dấu tiếng Việt về dạng dựng sẵn (NFC).
     *
     * Khoảng trắng đầu dòng được giữ lại vì là dấu hiệu bắt đầu đoạn ở file bị ngắt dòng cứng.
     *
     * @param file File văn bản.
     * @return Các dòng theo thứ tự, dòng trống là chuỗi rỗng.
     * @throws BookConversionException Nếu nội dung là dữ liệu nhị phân chứ không phải văn bản.
     * @throws java.io.IOException Nếu không đọc được file.
     */
    fun readLines(file: File): List<String> {
        val sample = file.inputStream().use { input ->
            val buffer = ByteArray(minOf(file.length(), SAMPLE_BYTES.toLong()).toInt())
            var size = 0
            while (size < buffer.size) {
                val read = input.read(buffer, size, buffer.size - size)
                if (read < 0) break
                size += read
            }
            buffer.copyOf(size)
        }
        val charset = detectCharset(sample)
            ?: throw BookConversionException(BookConversionErrorCode.INVALID_OR_CORRUPTED_FILE)
        return file.bufferedReader(charset).useLines { lines -> lines.map(::clean).toList() }
    }

    /**
     * Đoán bảng mã từ phần đầu file.
     *
     * @param bytes Phần đầu file.
     * @return Bảng mã khả dĩ nhất, hoặc `null` nếu trông như dữ liệu nhị phân.
     */
    fun detectCharset(bytes: ByteArray): Charset? {
        if (bytes.startsWith(0xEF, 0xBB, 0xBF)) return Charsets.UTF_8
        if (bytes.startsWith(0xFF, 0xFE)) return Charsets.UTF_16LE
        if (bytes.startsWith(0xFE, 0xFF)) return Charsets.UTF_16BE

        // Chữ Latin trong UTF-16 có một byte 0 ở cùng một phía của mỗi cặp byte.
        val pairs = bytes.size / 2
        val evenZeros = bytes.indices.count { it % 2 == 0 && bytes[it] == ZERO }
        val oddZeros = bytes.indices.count { it % 2 == 1 && bytes[it] == ZERO }
        if (oddZeros > pairs * UTF16_ZERO_RATIO && evenZeros < pairs * UTF16_STRAY_RATIO) return Charsets.UTF_16LE
        if (evenZeros > pairs * UTF16_ZERO_RATIO && oddZeros < pairs * UTF16_STRAY_RATIO) return Charsets.UTF_16BE
        if (evenZeros + oddZeros > bytes.size * BINARY_ZERO_RATIO) return null

        val (valid, invalid) = countUtf8Sequences(bytes)
        // Vài byte hỏng (file bị cắt cụt, ghép từ nhiều nguồn) không làm cả cuốn bị đọc bằng bảng mã khác.
        if (invalid == 0 || valid > invalid * UTF8_TOLERANCE) return Charsets.UTF_8

        val visible = bytes.count { it.toInt() and 0xFF > SPACE }
        val high = bytes.count { it < 0 }
        return Charset.forName(if (high * 2 > visible) "GB18030" else "windows-1258")
    }

    /**
     * Đếm các ký tự nhiều byte đúng và sai chuẩn UTF-8.
     *
     * @param bytes Dữ liệu cần kiểm tra.
     * @return Cặp (số ký tự đúng, số byte sai); ký tự bị cắt ở cuối mẫu không bị coi là sai.
     */
    private fun countUtf8Sequences(bytes: ByteArray): Pair<Int, Int> {
        var valid = 0
        var invalid = 0
        var index = 0
        while (index < bytes.size) {
            val lead = bytes[index].toInt() and 0xFF
            val length = when (lead) {
                in 0x00..0x7F -> 1
                in 0xC2..0xDF -> 2
                in 0xE0..0xEF -> 3
                in 0xF0..0xF4 -> 4
                else -> 0
            }
            if (length > 1 && index + length > bytes.size) break
            val complete = length > 0 && (1 until length).all { bytes[index + it].toInt() and 0xC0 == 0x80 }
            when {
                !complete -> invalid++
                length > 1 -> valid++
            }
            index += if (complete) length else 1
        }
        return valid to invalid
    }

    /**
     * Làm sạch một dòng: bỏ ký tự ẩn và ký tự điều khiển (không hợp lệ trong XHTML), đổi mọi loại khoảng trắng thành
     * dấu cách, bỏ khoảng trắng cuối dòng và ghép dấu tiếng Việt rời.
     *
     * @param line Dòng gốc.
     * @return Dòng đã làm sạch.
     */
    private fun clean(line: String): String {
        val text = if (line.none(::needsCleaning)) line else buildString(line.length) {
            line.forEach { char ->
                when {
                    char == '\t' || Character.getType(char) == Character.SPACE_SEPARATOR.toInt() -> append(' ')
                    !needsCleaning(char) -> append(char)
                }
            }
        }
        val trimmed = text.trimEnd()
        return if (Normalizer.isNormalized(trimmed, Normalizer.Form.NFC)) trimmed
        else Normalizer.normalize(trimmed, Normalizer.Form.NFC)
    }

    /**
     * Cho biết ký tự có phải thay hoặc bỏ không.
     *
     * @param char Ký tự cần xét.
     * @return `true` với ký tự điều khiển, khoảng trắng khác dấu cách và ký tự ẩn.
     */
    private fun needsCleaning(char: Char): Boolean = when (char) {
        in '\u0000'..'\u001F', in '\u007F'..'\u00A0' -> true
        in '\u2000'..'\u200F', '\u2028', '\u2029', '\u202F', '\u205F', '\u2060', '\u3000' -> true
        '\uFEFF', '\uFFFE', '\uFFFF' -> true
        else -> false
    }

    /**
     * So khớp các byte đầu file.
     *
     * @param prefix Các byte cần có, dạng số không dấu.
     * @return `true` nếu dữ liệu mở đầu bằng [prefix].
     */
    private fun ByteArray.startsWith(vararg prefix: Int): Boolean =
        size >= prefix.size && prefix.indices.all { this[it].toInt() and 0xFF == prefix[it] }

    private const val ZERO: Byte = 0
    private const val SPACE = 0x20
    private const val SAMPLE_BYTES = 1024 * 1024
    private const val UTF16_ZERO_RATIO = 0.3
    private const val UTF16_STRAY_RATIO = 0.02
    /** Văn bản thật không có byte 0; cho phép vài byte lẫn vào do tải hỏng. */
    private const val BINARY_ZERO_RATIO = 0.001
    private const val UTF8_TOLERANCE = 20
}
