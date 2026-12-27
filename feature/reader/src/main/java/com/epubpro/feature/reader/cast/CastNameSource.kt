package com.epubpro.feature.reader.cast

import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.model.TtsPlayerState
import com.epubpro.feature.reader.recap.StoryRecapBuilder

/**
 * Chỗ truyện đã tới, làm mốc chặn lộ tên nhân vật.
 *
 * @property chapterIndex Chương chứa mốc.
 * @property paragraphIndex Đoạn chứa mốc.
 * @property fraction Phần của đoạn đứng trước mốc (`0f..1f`).
 */
data class StoryMark(val chapterIndex: Int, val paragraphIndex: Int, val fraction: Float)

/** Lấy chữ đã đọc hoặc đã nghe để gợi ý tên nhân vật. */
object CastNameSource {

    /** Số chương gần nhất được quét, tính cả chương chứa mốc. */
    private const val MAX_CHAPTERS = 60

    /**
     * Chọn mốc: đang nghe sách này thì là câu đang nghe, không thì đầu trang đang xem.
     *
     * @param playerState Trạng thái giọng đọc.
     * @param bookId Sách đang mở.
     * @param page Đầu trang đang xem.
     * @return Mốc chặn.
     */
    fun mark(playerState: TtsPlayerState, bookId: String, page: StoryMark): StoryMark {
        val listening = when (playerState) {
            is TtsPlayerState.Preparing -> playerState.takeIf { it.bookId == bookId }
                ?.let { it.chapterIndex to it.currentChunk }
            is TtsPlayerState.Playing -> playerState.takeIf { it.bookId == bookId }
                ?.let { it.chapterIndex to it.currentChunk }
            is TtsPlayerState.Paused -> playerState.takeIf { it.bookId == bookId }
                ?.let { it.chapterIndex to it.currentChunk }
            else -> null
        }
        return listening?.let { (chapter, chunk) -> StoryMark(chapter, chunk.paragraphIndex, chunk.startFraction) }
            ?: page
    }

    /**
     * Gom các đoạn đứng trước mốc. Chương sau mốc không được nạp.
     *
     * @param mark Mốc chặn.
     * @param loadSentences Các câu chữ hiển thị của một chương theo bản đang đọc.
     * @return Các đoạn theo thứ tự truyện, mỗi đoạn là các câu.
     */
    suspend fun paragraphsBefore(
        mark: StoryMark,
        loadSentences: suspend (chapterIndex: Int) -> List<TtsChunk>
    ): List<List<String>> {
        val paragraphs = ArrayList<List<String>>()
        for (index in maxOf(0, mark.chapterIndex - MAX_CHAPTERS + 1)..mark.chapterIndex) {
            val all = loadSentences(index)
            val read = if (index == mark.chapterIndex) {
                StoryRecapBuilder.sentencesBeforePage(all, mark.paragraphIndex, mark.fraction)
            } else {
                all
            }
            read.groupBy { it.paragraphIndex }.values.forEach { paragraph -> paragraphs += paragraph.map { it.text } }
        }
        return paragraphs
    }
}
