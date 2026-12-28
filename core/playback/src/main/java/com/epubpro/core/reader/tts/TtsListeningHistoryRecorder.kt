package com.epubpro.core.reader.tts

import com.epubpro.domain.model.ListeningMark
import com.epubpro.domain.model.TtsChunk
import kotlinx.coroutines.Deferred

/**
 * Chọn lúc nào cần ghi lại chỗ đang nghe: đều đặn khi đang phát, và ngay trước khi người nghe nhảy đi chỗ khác.
 *
 * @param save Ghi một mốc của sách, báo `true` khi đã ghi xong thật.
 * @param now Giờ hiện tại, tính bằng mili giây epoch.
 */
internal class TtsListeningHistoryRecorder(
    private val save: (bookId: String, mark: ListeningMark) -> Deferred<Boolean>,
    private val now: () -> Long = System::currentTimeMillis
) {
    private var lastBookId: String? = null
    private var lastMark: ListeningMark? = null
    private var lastSave: Deferred<Boolean>? = null

    /**
     * Gọi khi bắt đầu đọc một câu; chỉ ghi nếu mốc trước của sách này đã đủ lâu.
     *
     * @param bookId ID sách đang nghe.
     * @param chapterIndex Chương đang nghe.
     * @param sentence Câu sắp đọc.
     */
    fun onSentenceStarted(bookId: String, chapterIndex: Int, sentence: TtsChunk) {
        val elapsed = lastMark?.takeIf { bookId == lastBookId }?.let { now() - it.recordedAt }
        if (elapsed != null && elapsed in 0 until INTERVAL_MS) return
        record(bookId, chapterIndex, sentence)
    }

    /**
     * Ghi ngay chỗ đang nghe, trừ khi nó vừa được ghi.
     *
     * @param bookId ID sách đang nghe.
     * @param chapterIndex Chương đang nghe.
     * @param sentence Câu đang đọc.
     */
    fun recordNow(bookId: String, chapterIndex: Int, sentence: TtsChunk) {
        val isAlreadyRecorded = bookId == lastBookId && lastMark?.let {
            it.chapterIndex == chapterIndex && it.paragraphIndex == sentence.paragraphIndex && it.fraction == sentence.startFraction
        } == true
        if (!isAlreadyRecorded) record(bookId, chapterIndex, sentence)
    }

    /**
     * Ghi ngay chỗ đang nghe và đợi tới khi biết chắc kết quả. Gọi hai lần sát nhau cho cùng một câu thì cả hai cùng đợi
     * một lần ghi.
     *
     * @param bookId ID sách đang nghe.
     * @param chapterIndex Chương đang nghe.
     * @param sentence Câu đang đọc.
     * @return `true` khi chỗ này đã được lưu; `false` thì lần gọi sau sẽ ghi lại.
     */
    suspend fun recordAndWait(bookId: String, chapterIndex: Int, sentence: TtsChunk): Boolean {
        recordNow(bookId, chapterIndex, sentence)
        val save = lastSave ?: return false
        val isSaved = save.await()
        if (!isSaved && lastSave === save) lastMark = null
        return isSaved
    }

    /**
     * Ghi một mốc và nhớ lại để tính nhịp cho lần sau.
     *
     * @param bookId ID sách.
     * @param chapterIndex Chương đang nghe.
     * @param sentence Câu đang nghe.
     */
    private fun record(bookId: String, chapterIndex: Int, sentence: TtsChunk) {
        val mark = ListeningMark(
            recordedAt = now(),
            chapterIndex = chapterIndex,
            paragraphIndex = sentence.paragraphIndex,
            fraction = sentence.startFraction,
            text = sentence.text.take(MAX_TEXT_CHARS)
        )
        lastBookId = bookId
        lastMark = mark
        lastSave = save(bookId, mark)
    }

    private companion object {
        const val INTERVAL_MS = 5 * 60 * 1_000L
        const val MAX_TEXT_CHARS = 160
    }
}
