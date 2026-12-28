package com.epubpro.domain.repository

import com.epubpro.domain.model.OnlineNovelDetail
import com.epubpro.domain.model.OnlineNovelSummary
import kotlinx.coroutines.flow.Flow

/**
 * Tình trạng giữ sẵn chương của một truyện online.
 *
 * @property count Số chương kế tiếp cần giữ, `0` là đang tắt.
 * @property savedChapters Số các chương đã có trên máy, đếm từ 1, tăng dần.
 * @property phase Việc tải đang ở đâu.
 */
data class OfflineChapters(
    val count: Int = 0,
    val savedChapters: List<Int> = emptyList(),
    val phase: OfflineChapterPhase = OfflineChapterPhase.IDLE
) {
    /** Các chương đã có, gom thành từng dải liền nhau. */
    val savedRanges: List<IntRange>
        get() = savedChapters.fold(emptyList()) { ranges, chapter ->
            val last = ranges.lastOrNull()
            if (last != null && chapter == last.last + 1) ranges.dropLast(1) + listOf(last.first..chapter)
            else ranges + listOf(chapter..chapter)
        }
}

/** Việc tải các chương giữ sẵn. */
enum class OfflineChapterPhase {
    /** Không có gì phải tải. */
    IDLE,

    /** Đang tải. */
    DOWNLOADING,

    /** Đang đợi có mạng hoặc đợi thử lại. */
    WAITING,

    /** Lần tải gần nhất hỏng, thử lại ngay cũng vô ích. */
    FAILED
}

/** Giữ sẵn vài chương kế tiếp của truyện online để đọc và nghe khi mất mạng. */
interface OfflineChapterKeeper {
    /**
     * Theo dõi tình trạng giữ sẵn.
     *
     * @param novelId Mã truyện trên máy chủ.
     * @return Tình trạng mới nhất, phát lại mỗi khi có thay đổi.
     */
    fun observe(novelId: String): Flow<OfflineChapters>

    /**
     * Bật, đổi số chương hoặc tắt. Chọn lại đúng số đang dùng thì kiểm tra và tải lại những chương máy chủ đã sửa.
     *
     * @param detail Truyện.
     * @param count Số chương kế tiếp cần giữ, `0` để tắt và xóa các chương đã giữ.
     * @param currentChapter Chương đang đọc, đếm từ 1.
     */
    suspend fun setCount(detail: OnlineNovelDetail, count: Int, currentChapter: Int)

    /**
     * Báo vừa mở một chương, để các chương giữ sẵn chạy theo chỗ đang đọc hoặc đang nghe. Không làm gì khi truyện
     * không bật giữ sẵn.
     *
     * @param novelId Mã truyện.
     * @param chapterNumber Số chương, đếm từ 1.
     * @param isListening `true` khi mở để nghe; chỗ đọc và chỗ nghe được giữ sẵn riêng.
     */
    fun onChapterOpened(novelId: String, chapterNumber: Int, isListening: Boolean)

    /**
     * Lấy các truyện đang có chương giữ sẵn, để hiện khi không tới được máy chủ.
     *
     * @return Các truyện của tài khoản đang đăng nhập.
     */
    suspend fun keptNovels(): List<OnlineNovelSummary>
}
