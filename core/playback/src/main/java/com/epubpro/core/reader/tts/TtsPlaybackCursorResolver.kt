package com.epubpro.core.reader.tts

import com.epubpro.domain.model.TtsChunk

/** Maps the private playback snapshot cursor back to a freshly segmented chapter. */
internal object TtsPlaybackCursorResolver {

    /** Phần đoạn bị làm tròn khi lưu; câu chỉ còn chừng này trên trang thì coi như đã hết. */
    private const val FRACTION_TOLERANCE = 0.002f

    fun sentenceIndexInParagraph(chunks: List<TtsChunk>, currentIndex: Int): Int {
        val current = chunks.getOrNull(currentIndex) ?: return 0
        return chunks.asSequence()
            .take(currentIndex)
            .count { it.paragraphIndex == current.paragraphIndex }
    }

    /**
     * Tìm câu để bắt đầu nghe từ chỗ đang xem trên trang.
     *
     * @param chunks Các câu của chương theo thứ tự đọc.
     * @param paragraphIndex Đoạn đầu tiên đang thấy trên trang.
     * @param paragraphFraction Phần của đoạn đã trôi qua đầu trang (`0f..1f`).
     * @return Chỉ số câu còn chữ trên trang; không có đoạn phù hợp thì trả về 0.
     */
    fun startIndexAt(chunks: List<TtsChunk>, paragraphIndex: Int, paragraphFraction: Float): Int =
        chunks.indexOfFirst { chunk ->
            chunk.paragraphIndex > paragraphIndex ||
                (chunk.paragraphIndex == paragraphIndex &&
                    chunk.endFraction > paragraphFraction + FRACTION_TOLERANCE)
        }.takeIf { it >= 0 } ?: chunks.indexOfFirst { it.paragraphIndex >= paragraphIndex }.coerceAtLeast(0)

    fun resolveChunkIndex(        chunks: List<TtsChunk>,
        paragraphIndex: Int,
        sentenceIndex: Int
    ): Int? {
        if (chunks.isEmpty()) return null

        val matchingIndices = chunks.indices.filter {
            chunks[it].paragraphIndex == paragraphIndex
        }
        if (matchingIndices.isNotEmpty()) {
            return matchingIndices[sentenceIndex.coerceIn(0, matchingIndices.lastIndex)]
        }

        return chunks.indexOfFirst { it.paragraphIndex >= paragraphIndex }
            .takeIf { it >= 0 }
            ?: chunks.lastIndex
    }
}
