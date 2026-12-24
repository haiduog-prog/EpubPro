package com.epubpro.core.reader.engine

import org.jsoup.parser.Parser

/**
 * Quy tắc Web Reader dùng khi tách chương từ file EPUB kho Drive (`epub_dir_source.py` của backend):
 * mục spine nào có văn bản (sau khi bỏ thẻ, gộp khoảng trắng) ngắn hơn [MIN_SERVER_CHAPTER_TEXT_LENGTH]
 * ký tự thì bị bỏ, không chiếm số chương. App cần cùng quy tắc để đổi vị trí spine sang số chương server.
 */
internal object EpubServerChapterRule {

    /** Số ký tự văn bản tối thiểu để server giữ một mục spine làm chương. */
    const val MIN_SERVER_CHAPTER_TEXT_LENGTH = 20

    private val HIDDEN_ELEMENTS = listOf("script", "style", "noscript")
    private const val MAX_ENTITY_LENGTH = 12
    private const val PARAGRAPH_BREAK = "\u0000"
    private const val PARAGRAPH_JOINER_LENGTH = 2 // server nối đoạn bằng "\n\n"

    private val regexOptions = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    private val commentRegex = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val droppedElementRegex = Regex("<(script|style|noscript)\\b[^>]*>.*?</\\1\\s*>", regexOptions)
    private val bodyRegex = Regex("<body\\b[^>]*>(.*?)(?:</body\\s*>|$)", regexOptions)
    private val headRegex = Regex("<head\\b[^>]*>.*?</head\\s*>", regexOptions)
    private val breakTagRegex = Regex(
        "</?(?:br|p|div|h[1-6]|li|blockquote|pre|section|article|tr|hr)\\b[^>]*>",
        RegexOption.IGNORE_CASE
    )
    private val anyTagRegex = Regex("<[^>]*>")
    // Các ký tự str.split() của Python coi là khoảng trắng.
    private val whitespaceRegex = Regex("[\\s\\p{Z}\\u001C-\\u001F\\u0085]+")

    /**
     * Cho biết server có giữ mục spine này làm một chương không.
     *
     * @param html Nội dung XHTML của mục spine.
     * @return `true` nếu văn bản đủ dài để server tính là chương.
     */
    fun countsAsServerChapter(html: String): Boolean =
        hasEnoughLeadingText(html) || serverTextLength(html) >= MIN_SERVER_CHAPTER_TEXT_LENGTH

    /**
     * Trả lời nhanh cho chương bình thường: dừng ngay khi thấy đủ chữ ở đầu `<body>`, thay vì chạy mọi biểu thức chính
     * quy trên cả chương (truyện vài nghìn chương mất hơn chục giây).
     *
     * Chỉ đếm chữ chắc chắn được [serverTextLength] tính (không đếm khoảng trắng, entity), nên `true` luôn đúng;
     * `false` nghĩa là chưa chắc và phải đếm đầy đủ.
     *
     * @param html Nội dung XHTML của mục spine.
     * @return `true` nếu chắc chắn đủ [MIN_SERVER_CHAPTER_TEXT_LENGTH] ký tự.
     */
    private fun hasEnoughLeadingText(html: String): Boolean {
        var index = 0
        var insideBody = false
        var count = 0
        while (index < html.length) {
            val char = html[index]
            if (char == '<') {
                val hidden = HIDDEN_ELEMENTS.firstOrNull { isTag(html, index + 1, it) }
                val end = when {
                    html.startsWith("<!--", index) -> html.indexOf("-->", index + 4).let { if (it < 0) it else it + 2 }
                    hidden != null -> html.indexOf("</$hidden", index, ignoreCase = true).let { if (it < 0) it else html.indexOf('>', it) }
                    else -> html.indexOf('>', index)
                }
                if (end < 0 || insideBody && isTag(html, index + 1, "/body")) return false
                // HTML hỏng kiểu "<<script>": để cách đếm đầy đủ quyết định.
                if (hidden == null && !html.startsWith("<!--", index) && html.lastIndexOf('<', end) != index) return false
                if (isTag(html, index + 1, "body")) insideBody = true
                index = end + 1
                continue
            }
            if (insideBody) {
                if (char == '&') {
                    val end = html.indexOf(';', index)
                    if (end < 0 || end - index > MAX_ENTITY_LENGTH) return false
                    index = end + 1
                    continue
                }
                if (char.isLetterOrDigit() && ++count >= MIN_SERVER_CHAPTER_TEXT_LENGTH) return true
            }
            index++
        }
        return false
    }

    /**
     * So khớp tên thẻ tại một vị trí.
     *
     * @param html Nội dung XHTML.
     * @param start Vị trí ngay sau dấu `<`.
     * @param name Tên thẻ viết thường, có thể kèm `/` ở đầu.
     * @return `true` nếu đúng thẻ [name], không phải thẻ khác có cùng phần đầu.
     */
    private fun isTag(html: String, start: Int, name: String): Boolean =
        html.startsWith(name, start, ignoreCase = true) && html.getOrNull(start + name.length)?.isLetterOrDigit() != true

    /**
     * Tính độ dài văn bản chương như server: chỉ lấy `<body>`, bỏ script/style/noscript, mỗi thẻ khối và
     * `<br>` là ranh giới đoạn, gộp khoảng trắng trong đoạn, bỏ đoạn rỗng, nối các đoạn bằng `"\n\n"`.
     * Đếm theo code point như `len()` của Python.
     *
     * @param html Nội dung XHTML của mục spine.
     * @return Số ký tự văn bản server nhìn thấy.
     */
    fun serverTextLength(html: String): Int {
        val withoutHidden = droppedElementRegex.replace(commentRegex.replace(html, ""), "")
        val body = bodyRegex.find(withoutHidden)?.groupValues?.get(1)
            ?: headRegex.replace(withoutHidden, "")
        val marked = breakTagRegex.replace(body, PARAGRAPH_BREAK)
        val text = Parser.unescapeEntities(anyTagRegex.replace(marked, ""), false)
        var length = 0
        var paragraphs = 0
        for (line in text.split(PARAGRAPH_BREAK)) {
            val words = line.split(whitespaceRegex).filter { it.isNotEmpty() }
            if (words.isEmpty()) continue
            length += words.sumOf { it.codePointCount(0, it.length) } + (words.size - 1)
            paragraphs++
        }
        if (paragraphs > 1) length += PARAGRAPH_JOINER_LENGTH * (paragraphs - 1)
        return length
    }
}
