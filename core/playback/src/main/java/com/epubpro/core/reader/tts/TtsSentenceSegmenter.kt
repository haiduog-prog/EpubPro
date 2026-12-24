package com.epubpro.core.reader.tts

import com.epubpro.domain.model.TtsChunk
import java.text.BreakIterator
import java.util.Locale

object TtsSentenceSegmenter {

    /**
     * Tách từng phần đoạn thành câu và tính vị trí của mỗi câu trong đoạn.
     *
     * @param chunks Các phần đoạn theo thứ tự đọc.
     * @param language Ngôn ngữ dùng để nhận ra ranh giới câu.
     * @return Các câu theo thứ tự đọc, đánh số lại từ 0.
     */
    fun segment(chunks: List<TtsChunk>, language: String = "vi"): List<TtsChunk> {
        var sentenceId = 0
        return chunks.flatMap { chunk ->
            val length = chunk.text.length.coerceAtLeast(1)
            val chunkSpan = chunk.endFraction - chunk.startFraction
            var searchFrom = 0
            splitSentences(chunk.text, language).map { sentence ->
                // Không tìm thấy khi khoảng trắng đã bị gộp: lấy ngay chỗ câu trước kết thúc.
                val start = chunk.text.indexOf(sentence, searchFrom).coerceAtLeast(searchFrom)
                searchFrom = (start + sentence.length).coerceAtMost(length)
                TtsChunk(
                    id = sentenceId++,
                    paragraphIndex = chunk.paragraphIndex,
                    text = sentence,
                    startFraction = chunk.startFraction + chunkSpan * start / length,
                    endFraction = chunk.startFraction + chunkSpan * searchFrom / length
                )
            }
        }
    }

    internal fun splitSentences(text: String, language: String = "vi"): List<String> {
        val normalized = text.replace(Regex("\\s+"), " ").trim()
        if (normalized.isEmpty()) return emptyList()

        val locale = if (language.equals("en", ignoreCase = true)) {
            Locale.ENGLISH
        } else {
            Locale("vi", "VN")
        }
        val iterator = BreakIterator.getSentenceInstance(locale).apply {
            setText(normalized)
        }
        val sentences = mutableListOf<String>()
        var start = iterator.first()
        var end = iterator.next()
        while (end != BreakIterator.DONE) {
            normalized.substring(start, end).trim()
                .takeIf { it.isNotEmpty() }
                ?.let(sentences::add)
            start = end
            end = iterator.next()
        }
        return sentences.ifEmpty { listOf(normalized) }
    }
}
