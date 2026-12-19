package com.epubpro.core.reader.tts

import com.epubpro.domain.model.ReaderParagraphSegmenter
import com.epubpro.domain.model.ReadingParagraphAnchor
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeVisitor

/**
 * Bảng ánh xạ hai chiều giữa chỉ số đoạn của trình đọc EPUB/TTS (cách tách của [TtsTextParser] và
 * `walkParagraphs` trong WebView) và `paragraph_index` của web Reader cho cùng một chương.
 *
 * @property ttsToWeb Phần tử `i` là `paragraph_index` web của đoạn EPUB/TTS thứ `i`.
 * @property webToTts Phần tử `w` là chỉ số đoạn EPUB/TTS chứa đoạn web thứ `w`.
 */
class WebParagraphAnchorMap internal constructor(
    private val ttsToWeb: IntArray,
    private val webToTts: IntArray
) {
    /** Số đoạn web tính được trong chương. */
    val webParagraphCount: Int get() = webToTts.size

    /**
     * Đổi đoạn EPUB/TTS đang đọc thành mốc đoạn web, tính từ đầu đoạn (offset 0).
     *
     * @param ttsParagraphIndex Chỉ số đoạn EPUB/TTS (đoạn đầu tiên đang hiển thị).
     * @return Mốc đoạn web, hoặc `null` nếu chương không có đoạn web nào.
     */
    fun toWebAnchor(ttsParagraphIndex: Int): ReadingParagraphAnchor? {
        if (ttsToWeb.isEmpty() || webToTts.isEmpty()) return null
        val webIndex = ttsToWeb[ttsParagraphIndex.coerceIn(0, ttsToWeb.lastIndex)]
        return ReadingParagraphAnchor(index = webIndex, offset = 0f)
    }

    /**
     * Đổi mốc đoạn web về chỉ số đoạn EPUB/TTS để trình đọc nhảy tới. Đoạn web không còn tồn tại
     * (chương bị rút ngắn) thì về đoạn cuối.
     *
     * @param anchor Mốc đoạn web từ server.
     * @return Chỉ số đoạn EPUB/TTS, hoặc `null` nếu chương không có đoạn nào.
     */
    fun toTtsParagraphIndex(anchor: ReadingParagraphAnchor): Int? {
        if (webToTts.isEmpty() || ttsToWeb.isEmpty()) return null
        if (anchor.index > webToTts.lastIndex) return ttsToWeb.lastIndex
        return webToTts[anchor.index.coerceAtLeast(0)]
    }
}

/**
 * Dựng [WebParagraphAnchorMap] từ HTML chương EPUB.
 *
 * Đoạn web được tính như server tách chữ từ EPUB (`_extract_chapter_text_and_title` ở backend):
 * ngắt đoạn ở đầu/cuối mỗi thẻ khối và ở `<br>`, gộp khoảng trắng, bỏ đoạn rỗng; sau đó web bỏ thêm
 * đoạn chỉ gồm emoji ([ReaderParagraphSegmenter.countsAsParagraph]). Đoạn EPUB/TTS được tính giống
 * [TtsTextParser]: theo thẻ khối gần nhất, chỉ giữ đoạn có hơn 1 ký tự.
 */
object WebParagraphAnchorMapper {

    private val serverBlockTags = setOf(
        "p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "li", "blockquote", "pre",
        "section", "article", "tr", "hr"
    )
    private val ttsBlockTags = setOf(
        "body", "section", "article", "main", "center", "td", "th", "p",
        "h1", "h2", "h3", "h4", "h5", "h6", "li", "blockquote", "div"
    )
    private val whitespace = Regex("[${ReaderParagraphSegmenter.WHITESPACE_CLASS}\\u0085]+")

    /**
     * Phân tích HTML chương và dựng bảng ánh xạ. Hàm nặng (parse Jsoup), gọi ngoài main thread.
     *
     * @param html HTML chương đang hiển thị trong trình đọc.
     * @return Bảng ánh xạ; rỗng (mọi phép đổi trả `null`) nếu chương không có chữ.
     */
    fun build(html: String): WebParagraphAnchorMap {
        if (html.isBlank()) return WebParagraphAnchorMap(IntArray(0), IntArray(0))
        val body = Jsoup.parse(html).body()
        val collector = Collector()
        body.traverse(collector)
        collector.finishTtsParagraph()
        return collector.toMap()
    }

    /** Duyệt DOM một lượt, ghi nhận đồng thời đoạn kiểu server và đoạn kiểu TTS của từng text node. */
    private class Collector : NodeVisitor {
        private val serverSegments = mutableListOf(StringBuilder())
        private val ttsParagraphSegments = mutableListOf<List<Int>>()
        private var currentBlock: Element? = null
        private var currentText = StringBuilder()
        private var currentSegments = mutableListOf<Int>()

        /**
         * Xử lý node khi vào: text node gán vào đoạn server và đoạn TTS; `<br>`/thẻ khối ngắt đoạn server.
         *
         * @param node Node đang duyệt.
         * @param depth Độ sâu trong cây DOM (không dùng).
         */
        override fun head(node: Node, depth: Int) {
            when (node) {
                is TextNode -> onText(node)
                is Element -> {
                    val tag = node.tagName().lowercase()
                    if (tag == "br") {
                        breakServerSegment()
                        if (currentBlock != null) currentText.append(' ')
                    } else if (tag in serverBlockTags) {
                        breakServerSegment()
                    }
                }
            }
        }

        /**
         * Xử lý node khi ra: thẻ khối kết thúc cũng ngắt đoạn server như backend.
         *
         * @param node Node vừa duyệt xong.
         * @param depth Độ sâu trong cây DOM (không dùng).
         */
        override fun tail(node: Node, depth: Int) {
            if (node is Element && node.tagName().lowercase() in serverBlockTags) {
                breakServerSegment()
            }
        }

        /**
         * Gán text node vào đoạn TTS theo thẻ khối gần nhất và vào đoạn server hiện tại.
         *
         * @param node Text node trong body.
         */
        private fun onText(node: TextNode) {
            var block = node.parent() as? Element
            while (block != null && block.tagName().lowercase() !in ttsBlockTags) {
                block = block.parent()
            }
            if (block == null) return
            if (block != currentBlock) {
                finishTtsParagraph()
                currentBlock = block
            }
            val text = node.wholeText
            currentText.append(text)
            serverSegments.last().append(text)
            if (text.isNotBlank()) currentSegments.add(serverSegments.lastIndex)
        }

        /** Mở đoạn server mới nếu đoạn hiện tại đã có chữ (tránh đoạn rỗng liên tiếp). */
        private fun breakServerSegment() {
            if (serverSegments.last().isNotEmpty()) serverSegments.add(StringBuilder())
        }

        /** Chốt đoạn TTS hiện tại, giữ lại nếu có hơn 1 ký tự như [TtsTextParser]. */
        fun finishTtsParagraph() {
            if (currentBlock != null && currentText.toString().trim().length > 1) {
                ttsParagraphSegments.add(currentSegments.toList())
            }
            currentText = StringBuilder()
            currentSegments = mutableListOf()
        }

        /**
         * Đánh số đoạn web từ các đoạn server và dựng bảng ánh xạ hai chiều với đoạn TTS.
         *
         * @return Bảng ánh xạ của chương.
         */
        fun toMap(): WebParagraphAnchorMap {
            // Đoạn server → paragraph_index web (-1 nếu server/web bỏ đoạn đó)
            var nextWebIndex = 0
            val segmentToWeb = IntArray(serverSegments.size) { i ->
                val cleaned = serverSegments[i].toString().replace(whitespace, " ").trim()
                if (cleaned.isNotEmpty() && ReaderParagraphSegmenter.countsAsParagraph(cleaned)) {
                    nextWebIndex++
                } else {
                    -1
                }
            }
            val webCount = nextWebIndex

            var previousWeb = 0
            val ttsToWeb = IntArray(ttsParagraphSegments.size) { i ->
                val web = ttsParagraphSegments[i].map { segmentToWeb[it] }.filter { it >= 0 }.minOrNull()
                (web ?: previousWeb).also { previousWeb = it }
            }

            val webToTts = IntArray(webCount) { -1 }
            ttsParagraphSegments.forEachIndexed { ttsIndex, segments ->
                segments.forEach { segment ->
                    val web = segmentToWeb[segment]
                    if (web >= 0 && webToTts[web] < 0) webToTts[web] = ttsIndex
                }
            }
            // Đoạn web không thuộc đoạn TTS nào (TTS bỏ đoạn 1 ký tự): lấy đoạn TTS kế tiếp
            var following = ttsParagraphSegments.lastIndex.coerceAtLeast(0)
            for (w in webToTts.indices.reversed()) {
                if (webToTts[w] < 0) webToTts[w] = following else following = webToTts[w]
            }
            return WebParagraphAnchorMap(ttsToWeb, webToTts)
        }
    }
}
