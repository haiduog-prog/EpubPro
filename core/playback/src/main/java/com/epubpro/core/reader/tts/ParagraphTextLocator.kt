package com.epubpro.core.reader.tts

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeVisitor
import java.text.Normalizer
import kotlin.math.roundToInt

/** Tìm lại vị trí của một đoạn trích trong chương, để mở Reader đúng chỗ của kết quả tìm kiếm. */
object ParagraphTextLocator {

    private val WHITESPACE = Regex("\\s+")

    /** Dấu cho biết đoạn trích bắt đầu giữa đoạn văn. */
    private const val CUT_MARK = "…"

    /** Số ký tự ngữ cảnh giữ lại khi đoạn trích đầy đủ không khớp. */
    private const val SHORT_CONTEXT = 12

    /**
     * Trích chữ bắt đầu tại các vị trí đã lưu, để người đọc nhận ra từng dấu trang.
     * Hàm parse cả chương nên phải gọi ngoài main thread.
     *
     * @param html HTML chương.
     * @param positions Các vị trí trong chương.
     * @param maxChars Số ký tự tối đa của mỗi đoạn trích.
     * @return Đoạn trích theo đúng thứ tự của [positions]; chuỗi rỗng khi vị trí không còn trong chương.
     */
    fun excerpts(html: String, positions: List<EpubParagraphPosition>, maxChars: Int): List<String> {
        val paragraphs = TtsTextParser.paragraphTexts(html).map { it.trim().replace(WHITESPACE, " ") }
        return positions.map { position ->
            val paragraph = paragraphs.getOrNull(position.index) ?: return@map ""
            // Phần đoạn đã bị làm tròn khi lưu nên lùi về đầu từ gần nhất.
            var start = (position.fraction * paragraph.length).roundToInt().coerceIn(0, paragraph.length)
            while (start in 1..<paragraph.length && paragraph[start - 1] != ' ') start--
            val excerpt = StringBuilder(paragraph.substring(start).trim())
            var next = position.index + 1
            while (excerpt.length < maxChars && next < paragraphs.size) {
                if (excerpt.isNotEmpty()) excerpt.append(' ')
                excerpt.append(paragraphs[next++])
            }
            (if (start > 0) CUT_MARK else "") + excerpt.take(maxChars).trim()
        }
    }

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
     * Tìm chỉ số đoạn chứa phần tử neo có `id` hoặc `name` khớp [fragmentId] trong HTML chương.
     *
     * Sử dụng cùng quy tắc duyệt đoạn với [TtsTextParser.paragraphTexts] để mở đúng vị trí của liên kết
     * dạng `chapter.xhtml#anchor`. Nếu neo đặt trên thẻ trống ngay trước đoạn văn thì chọn đoạn văn kế tiếp.
     * Hàm parse cả chương nên phải gọi ngoài main thread.
     *
     * @param html HTML chương đích.
     * @param fragmentId Tên neo không kèm dấu `#`.
     * @return Vị trí đầu đoạn tương ứng, hoặc `null` nếu không tìm thấy neo trong chương.
     */
    fun locateAnchor(html: String, fragmentId: String): EpubParagraphPosition? {
        if (html.isBlank() || fragmentId.isBlank()) return null
        val blockTags = setOf(
            "body", "section", "article", "main", "center", "td", "th",
            "p", "h1", "h2", "h3", "h4", "h5", "h6", "li", "blockquote", "div"
        )
        var currentBlock: Element? = null
        var currentText = StringBuilder()
        var currentBlockHasAnchor = false
        var pendingAnchorForNextBlock = false
        var paragraphIndex = 0
        var resolvedIndex: Int? = null

        fun isInsideBlock(element: Element, block: Element?): Boolean {
            if (block == null) return false
            var cursor: Element? = element
            while (cursor != null) {
                if (cursor === block) return true
                cursor = cursor.parent()
            }
            return false
        }

        fun finishBlock() {
            if (currentBlock != null && currentText.toString().trim().length > 1) {
                if (resolvedIndex == null && currentBlockHasAnchor) {
                    resolvedIndex = paragraphIndex
                }
                paragraphIndex++
                currentBlockHasAnchor = false
            } else if (currentBlockHasAnchor) {
                pendingAnchorForNextBlock = true
                currentBlockHasAnchor = false
            }
        }

        Jsoup.parse(html).body().traverse(object : NodeVisitor {
            override fun head(node: Node, depth: Int) {
                if (resolvedIndex != null) return
                if (node is Element) {
                    val idAttr = node.attr("id")
                    val nameAttr = node.attr("name")
                    if (idAttr == fragmentId || nameAttr == fragmentId) {
                        // Neo nội tuyến thuộc đoạn chứa nó, kể cả khi trước nó mới chỉ có khoảng trắng.
                        val isInline = node.tagName().lowercase() !in blockTags
                        if (isInline && isInsideBlock(node, currentBlock)) {
                            currentBlockHasAnchor = true
                        } else {
                            pendingAnchorForNextBlock = true
                        }
                    } else if (node.tagName().equals("br", ignoreCase = true) && currentBlock != null) {
                        currentText.append(" ")
                    }
                } else if (node is TextNode) {
                    var block = node.parent() as? Element
                    while (block != null && block.tagName().lowercase() !in blockTags) {
                        block = block.parent()
                    }
                    if (block != null) {
                        if (block != currentBlock) {
                            finishBlock()
                            currentBlock = block
                            currentText = StringBuilder()
                            if (pendingAnchorForNextBlock) {
                                currentBlockHasAnchor = true
                                pendingAnchorForNextBlock = false
                            }
                        }
                        currentText.append(node.wholeText)
                    }
                }
            }

            override fun tail(node: Node, depth: Int) {}
        })
        finishBlock()

        return resolvedIndex?.let { EpubParagraphPosition(index = it, fraction = 0f) }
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
