package com.epubpro.core.reader.tts

import java.text.Normalizer

/** Tìm lại vị trí của một đoạn trích trong chương, để mở Reader đúng chỗ của kết quả tìm kiếm. */
object ParagraphTextLocator {

    /** Số ký tự ngữ cảnh giữ lại khi đoạn trích đầy đủ không khớp. */
    private const val SHORT_CONTEXT = 12

    /**
     * Tìm đoạn chứa phần khớp của [snippet].
     *
     * Khoảng trắng được bỏ qua vì chỉ mục tìm kiếm nối các đoạn bằng dấu cách. Nếu cả đoạn trích không có
     * trong chương (nội dung đã đổi sau khi đánh chỉ mục) thì thử phần ngắn hơn quanh chỗ khớp.
     * Hàm parse cả chương nên phải gọi ngoài main thread.
     *
     * @param html HTML chương.
     * @param snippet Đoạn trích nguyên văn từ nội dung chương.
     * @param matchStart Vị trí phần khớp trong [snippet].
     * @param matchLength Độ dài phần khớp.
     * @return Vị trí đầu phần khớp, hoặc `null` nếu không tìm thấy.
     */
    fun locate(html: String, snippet: String, matchStart: Int, matchLength: Int): EpubParagraphPosition? {
        if (html.isBlank() || matchLength <= 0 || matchStart !in snippet.indices) return null
        val paragraphs = TtsTextParser.paragraphTexts(html).map(::compact)
        val chapter = paragraphs.joinToString(separator = "")
        val before = compact(snippet.substring(0, matchStart))
        val match = compact(snippet.substring(matchStart, (matchStart + matchLength).coerceAtMost(snippet.length)))
        val after = compact(snippet.substring((matchStart + matchLength).coerceAtMost(snippet.length)))
        if (match.isEmpty()) return null

        val attempts = listOf(
            before to after,
            before.takeLast(SHORT_CONTEXT) to after.take(SHORT_CONTEXT),
            "" to ""
        )
        val offset = attempts.firstNotNullOfOrNull { (head, tail) ->
            chapter.indexOf(head + match + tail).takeIf { it >= 0 }?.plus(head.length)
        } ?: return null

        var paragraphStart = 0
        paragraphs.forEachIndexed { index, paragraph ->
            if (offset < paragraphStart + paragraph.length) {
                return EpubParagraphPosition(index, (offset - paragraphStart).toFloat() / paragraph.length)
            }
            paragraphStart += paragraph.length
        }
        return null
    }

    /**
     * Bỏ khoảng trắng và đưa chữ về NFC để so khớp.
     *
     * @param text Chữ gốc.
     * @return Chữ chỉ còn ký tự nhìn thấy được.
     */
    private fun compact(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFC).filterNot { it.isWhitespace() || it == '\u00A0' }
}
