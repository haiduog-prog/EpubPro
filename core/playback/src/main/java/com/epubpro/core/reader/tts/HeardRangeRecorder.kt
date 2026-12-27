package com.epubpro.core.reader.tts

import com.epubpro.domain.model.ReadRange
import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.repository.ReadRangeRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Ghi những câu đã nghe hết vào phần đã đọc của sách, để hỏi đáp chỉ tìm trong phần người nghe đã biết.
 *
 * Gom vài câu rồi mới ghi vì nghe nhiều giờ liền. Chạy trong scope riêng để lần ghi cuối không mất khi service đóng.
 * Mọi hàm gọi trên cùng một luồng.
 */
@Singleton
class HeardRangeRecorder internal constructor(
    private val ranges: ReadRangeRepository,
    private val scope: CoroutineScope
) {
    @Inject
    constructor(ranges: ReadRangeRepository) : this(ranges, CoroutineScope(SupervisorJob() + Dispatchers.IO))

    /**
     * Khoảng đang gom.
     *
     * @property bookId Sách.
     * @property chapterIndex Chương.
     * @property title Tên chương.
     * @property range Khoảng đã nghe liền nhau.
     * @property count Số câu đã gom.
     */
    private data class Pending(
        val bookId: String,
        val chapterIndex: Int,
        val title: String,
        val range: ReadRange,
        val count: Int
    )

    private var pending: Pending? = null

    /**
     * Ghi nhận một câu vừa đọc xong.
     *
     * @param bookId Sách đang nghe.
     * @param chapterIndex Chương chứa câu.
     * @param chapterTitle Tên chương.
     * @param chunk Câu theo chữ gốc của chương.
     * @param isFirst `true` khi không còn câu nào đứng trước trong chương.
     * @param isLast `true` khi là câu cuối chương.
     * @param continues `true` khi nối ngay sau câu vừa nghe; phần không đọc ở giữa (dòng bị lọc) được tính luôn.
     */
    fun onSentenceHeard(
        bookId: String,
        chapterIndex: Int,
        chapterTitle: String,
        chunk: TtsChunk,
        isFirst: Boolean,
        isLast: Boolean,
        continues: Boolean
    ) {
        val start = if (isFirst) 0.0 else ReadRange.position(chunk.paragraphIndex, chunk.startFraction)
        val end = if (isLast) ReadRange.CHAPTER_END else ReadRange.position(chunk.paragraphIndex, chunk.endFraction)
        val joined = pending?.takeIf { continues && it.bookId == bookId && it.chapterIndex == chapterIndex }
        if (joined == null) flush()
        val next = joined?.copy(range = joined.range.copy(end = maxOf(joined.range.end, end)), count = joined.count + 1)
            ?: Pending(bookId, chapterIndex, chapterTitle, ReadRange(start, end), 1)
        pending = next
        // Giữ lại đầu nối để câu sau vẫn liền với phần đã ghi.
        if (isLast || next.count >= BATCH) {
            save(next)
            pending = if (isLast) null else next.copy(range = ReadRange(next.range.end, next.range.end), count = 0)
        }
    }

    /** Ghi ngay phần đang gom: khi tạm dừng, đổi chỗ nghe hoặc đóng máy đọc. */
    fun flush() {
        pending?.let(::save)
        pending = null
    }

    /**
     * Lưu một khoảng ở nền.
     *
     * @param part Khoảng cần lưu; rỗng thì bỏ qua.
     */
    private fun save(part: Pending) {
        if (part.bookId.isEmpty() || part.range.end <= part.range.start) return
        scope.launch { runCatching { ranges.add(part.bookId, part.chapterIndex, part.title, part.range) } }
    }

    private companion object {
        const val BATCH = 8
    }
}
