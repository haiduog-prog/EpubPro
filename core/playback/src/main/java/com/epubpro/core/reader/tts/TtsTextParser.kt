package com.epubpro.core.reader.tts

import android.util.Log
import com.epubpro.domain.model.ReaderParagraphSegmenter
import com.epubpro.domain.model.TtsChunk
import org.jsoup.Jsoup

object TtsTextParser {

    private const val TAG = "TtsTextParser"
    private const val DEFAULT_MAX_CHUNK_LENGTH = 280

    /**
     * Cắt chữ thành các phần vừa sức một lần đọc, ưu tiên cắt ở cuối câu rồi tới khoảng trắng.
     *
     * @param text Chữ cần cắt.
     * @param maxLength Độ dài tối đa của mỗi phần.
     * @return Các phần theo thứ tự; rỗng khi [text] không có chữ.
     */
    fun splitTextForSpeech(
        text: String,
        maxLength: Int = DEFAULT_MAX_CHUNK_LENGTH
    ): List<String> {
        require(maxLength > 0)
        var remaining = text.replace(Regex("\\s+"), " ").trim()
        if (remaining.isEmpty()) return emptyList()

        val result = mutableListOf<String>()
        while (remaining.length > maxLength) {
            val sentenceBoundary = listOf(". ", "! ", "? ", "\u2026 ")
                .maxOf { remaining.lastIndexOf(it, startIndex = maxLength - 1) }
            val wordBoundary = remaining.lastIndexOf(' ', startIndex = maxLength)
            val cutIndex = when {
                sentenceBoundary >= maxLength / 3 -> sentenceBoundary + 1
                wordBoundary >= maxLength / 3 -> wordBoundary
                else -> maxLength
            }
            result += remaining.substring(0, cutIndex).trim()
            remaining = remaining.substring(cutIndex).trimStart()
        }
        if (remaining.isNotEmpty()) result += remaining
        return result
    }

    /**
     * Tách chương thành các đoạn, cùng cách đánh số với `walkParagraphs` trong WebView.
     *
     * @param htmlContent HTML chương.
     * @return Chữ của từng đoạn, chưa gộp khoảng trắng.
     */
    fun paragraphTexts(htmlContent: String): List<String> {
        val blockTagsSet = setOf("body", "section", "article", "main", "center", "td", "th", "p", "h1", "h2", "h3", "h4", "h5", "h6", "li", "blockquote", "div")
        val paragraphs = mutableListOf<String>()
        var currentBlock: org.jsoup.nodes.Element? = null
        var currentText = java.lang.StringBuilder()

        Jsoup.parse(htmlContent).body().traverse(object : org.jsoup.select.NodeVisitor {
            override fun head(node: org.jsoup.nodes.Node, depth: Int) {
                if (node is org.jsoup.nodes.TextNode) {
                    var block: org.jsoup.nodes.Element? = node.parent() as? org.jsoup.nodes.Element
                    while (block != null && !blockTagsSet.contains(block.tagName().lowercase())) {
                        block = block.parent() as? org.jsoup.nodes.Element
                    }
                    if (block != null) {
                        if (block != currentBlock) {
                            if (currentBlock != null && currentText.toString().trim().length > 1) {
                                paragraphs.add(currentText.toString())
                            }
                            currentBlock = block
                            currentText = java.lang.StringBuilder()
                        }
                        currentText.append(node.wholeText)
                    }
                } else if (node is org.jsoup.nodes.Element && node.tagName().lowercase() == "br") {
                    if (currentBlock != null) {
                        currentText.append(" ")
                    }
                }
            }
            override fun tail(node: org.jsoup.nodes.Node, depth: Int) {}
        })

        if (currentBlock != null && currentText.toString().trim().length > 1) {
            paragraphs.add(currentText.toString())
        }
        return paragraphs
    }

    /**
     * Parse XHTML/HTML content of an EPUB chapter into a list of TtsChunks.
     * Each chunk represents a clean sentence or paragraph with plain text.
     */
    fun parseHtmlToChunks(htmlContent: String): List<TtsChunk> {
        if (htmlContent.isBlank()) return emptyList()

        return try {
            chunksOf(paragraphTexts(htmlContent))
        } catch (error: Exception) {
            Log.e(TAG, "Failed to parse chapter HTML for TTS", error)
            emptyList()
        }
    }

    /**
     * Tách chương truyện online (chữ thuần) thành các phần để đọc.
     *
     * Đoạn được đếm như web Reader nên số đoạn của câu đang nghe dùng thẳng được làm mốc `paragraph_index`.
     *
     * @param content Nội dung chương lấy từ server.
     * @return Các phần theo thứ tự đọc; rỗng khi chương không có chữ.
     */
    fun parsePlainTextToChunks(content: String): List<TtsChunk> =
        chunksOf(ReaderParagraphSegmenter.splitParagraphs(content))

    /**
     * Cắt từng đoạn thành các phần vừa sức một lần đọc, kèm vị trí của phần đó trong đoạn.
     *
     * @param paragraphs Chữ của từng đoạn, theo đúng thứ tự đánh số.
     * @return Các phần theo thứ tự đọc; đoạn chỉ có một ký tự thì bỏ qua nhưng vẫn giữ số thứ tự.
     */
    private fun chunksOf(paragraphs: List<String>): List<TtsChunk> {
        val chunks = mutableListOf<TtsChunk>()
        paragraphs.forEachIndexed { paragraphIndex, paragraph ->
            val plainText = paragraph.replace(Regex("\\s+"), " ").trim()
            if (plainText.length <= 1) return@forEachIndexed
            var searchFrom = 0
            splitTextForSpeech(plainText).forEach { speechText ->
                val start = plainText.indexOf(speechText, searchFrom).coerceAtLeast(searchFrom)
                searchFrom = (start + speechText.length).coerceAtMost(plainText.length)
                chunks += TtsChunk(
                    id = chunks.size,
                    paragraphIndex = paragraphIndex,
                    text = speechText,
                    startFraction = start.toFloat() / plainText.length,
                    endFraction = searchFrom.toFloat() / plainText.length
                )
            }
        }
        return chunks
    }
}
