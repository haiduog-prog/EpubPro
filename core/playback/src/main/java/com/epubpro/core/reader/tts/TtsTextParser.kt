package com.epubpro.core.reader.tts

import android.util.Log
import com.epubpro.domain.model.TtsChunk
import org.jsoup.Jsoup

object TtsTextParser {

    private const val TAG = "TtsTextParser"
    private const val DEFAULT_MAX_CHUNK_LENGTH = 280

    internal fun splitTextForSpeech(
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
    internal fun paragraphTexts(htmlContent: String): List<String> {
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

        val chunks = mutableListOf<TtsChunk>()
        
        try {
            var chunkId = 0
            var paragraphIndex = 0

            for (paragraph in paragraphTexts(htmlContent)) {
                val plainText = paragraph.replace(Regex("\\s+"), " ").trim()
                if (plainText.isNotBlank() && plainText.length > 1) {
                    var searchFrom = 0
                    splitTextForSpeech(plainText).forEach { speechText ->
                        val start = plainText.indexOf(speechText, searchFrom).coerceAtLeast(searchFrom)
                        searchFrom = (start + speechText.length).coerceAtMost(plainText.length)
                        chunks.add(
                            TtsChunk(
                                id = chunkId++,
                                paragraphIndex = paragraphIndex,
                                text = speechText,
                                startFraction = start.toFloat() / plainText.length,
                                endFraction = searchFrom.toFloat() / plainText.length
                            )
                        )
                    }
                }
                paragraphIndex++
            }
            
        } catch (error: Exception) {
            Log.e(TAG, "Failed to parse chapter HTML for TTS", error)
        }

        return chunks
    }
}
