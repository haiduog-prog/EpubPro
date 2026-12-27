package com.epubpro.core.reader.tts.scene

import com.epubpro.core.reader.filter.ContentSanitizer
import com.epubpro.core.reader.filter.WholeParagraphFilter
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.SceneMood
import com.epubpro.domain.model.TtsChunk

/**
 * Ghép chữ hiển thị của một chương theo đoạn rồi chấm loại cảnh. Chạy ngoài main thread.
 *
 * @param chunks Các câu của chương.
 * @param rules Quy tắc lọc chữ hiển thị.
 * @return Loại cảnh theo `paragraphIndex`.
 */
internal fun paragraphMoods(chunks: List<TtsChunk>, rules: ContentFilterPreferences): Map<Int, SceneMood> {
    val whole = WholeParagraphFilter(chunks, rules)
    val paragraphs = LinkedHashMap<Int, StringBuilder>()
    chunks.forEachIndexed { index, chunk ->
        val text = whole.textFor(index) ?: ContentSanitizer.sanitize(chunk.text, rules)
        paragraphs.getOrPut(chunk.paragraphIndex) { StringBuilder() }.append(text).append(' ')
    }
    val detected = SceneMoodDetector.detect(paragraphs.values.map { it.toString() })
    return paragraphs.keys.zip(detected).toMap()
}
