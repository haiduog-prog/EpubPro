package com.epubpro.domain.repository

import com.epubpro.domain.model.OnlineNovelDetail
import com.epubpro.domain.model.OnlineNovelSummary
import kotlinx.coroutines.flow.Flow

/** Mức giữ sẵn người dùng chọn. */
sealed interface OfflineAmount {
    /** Không giữ. */
    data object Off : OfflineAmount

    /**
     * Giữ theo số chương.
     *
     * @property count Số chương kế tiếp.
     */
    data class Chapters(val count: Int) : OfflineAmount

    /**
     * Giữ đủ chương để nghe được một khoảng thời gian.
     *
     * @property minutes Số phút nghe ở tốc độ đang chọn, chưa tính phần còn lại của chương đang nghe.
     */
    data class ListeningTime(val minutes: Int) : OfflineAmount
}

/**
 * Phần nghe được liên tục khi mất mạng.
 *
 * @property fromChapter Chương đang nghe hoặc đang đọc, đếm từ 1.
 * @property untilChapter Chương cuối trước chương thiếu đầu tiên; nhỏ hơn [fromChapter] khi chính chương đó chưa có.
 * @property durationMs Thời gian nghe ước tính, tính từ chỗ đang nghe trong chương.
 */
data class OfflineListening(val fromChapter: Int, val untilChapter: Int, val durationMs: Long)

/**
 * Tình trạng giữ sẵn chương của một truyện online.
 *
 * @property amount Mức đang chọn.
 * @property savedChapters Số các chương đã có trên máy, đếm từ 1, tăng dần.
 * @property phase Việc tải đang ở đâu.
 * @property listening Phần nghe được liên tục, `null` khi đang tắt.
 */
data class OfflineChapters(
    val amount: OfflineAmount = OfflineAmount.Off,
    val savedChapters: List<Int> = emptyList(),
    val phase: OfflineChapterPhase = OfflineChapterPhase.IDLE,
    val listening: OfflineListening? = null
) {
    /** `true` khi đang bật giữ sẵn. */
    val isOn: Boolean get() = amount != OfflineAmount.Off

    /** `true` khi đã tải xong mà vẫn chưa đủ thời gian đã chọn, vì các chương sau chưa có trên máy chủ. */
    val isShortOfTime: Boolean
        get() = amount is OfflineAmount.ListeningTime && phase == OfflineChapterPhase.IDLE &&
            listening != null && listening.durationMs < amount.minutes * 60_000L &&
            // Có chương ở ngay sau chỗ thiếu thì chỗ thiếu là do mất file trên máy, không phải do máy chủ.
            listening.untilChapter + 2 !in savedChapters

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
     * Bật, đổi mức hoặc tắt. Chọn lại đúng mức đang dùng thì kiểm tra và tải lại những chương máy chủ đã sửa.
     *
     * @param detail Truyện.
     * @param amount Mức cần giữ, [OfflineAmount.Off] để tắt và xóa các chương đã giữ.
     * @param currentChapter Chương đang đọc, đếm từ 1.
     */
    suspend fun setAmount(detail: OnlineNovelDetail, amount: OfflineAmount, currentChapter: Int)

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
