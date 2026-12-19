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
        serverTextLength(html) >= MIN_SERVER_CHAPTER_TEXT_LENGTH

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
