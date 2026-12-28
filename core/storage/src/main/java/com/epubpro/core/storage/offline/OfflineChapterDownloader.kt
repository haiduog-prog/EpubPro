package com.epubpro.core.storage.offline

import com.epubpro.core.storage.network.OnlineNovelRepositoryImpl
import com.epubpro.core.storage.network.isServerUnreachable
import com.epubpro.domain.model.ListeningPace
import com.epubpro.domain.model.OnlineNovelDetail
import retrofit2.HttpException
import javax.inject.Inject

/** Kết quả một lượt tải các chương giữ sẵn. */
internal enum class OfflineFillResult {
    /** Đã có đủ, hoặc các chương còn lại chưa có bản đọc trên máy chủ. */
    DONE,

    /** Chưa tới được máy chủ, nên thử lại sau. */
    RETRY,

    /** Máy chủ từ chối, thử lại ngay cũng vô ích. */
    FAILED
}

/** Tải các chương mà truyện đang cần giữ sẵn. */
class OfflineChapterDownloader @Inject constructor(
    private val store: OfflineChapterStore,
    private val novels: OnlineNovelRepositoryImpl
) {
    /**
     * Tải những chương còn thiếu hoặc đã được sửa trên máy chủ, rồi xóa các chương đã qua.
     *
     * @param novelId Mã truyện.
     * @param pace Tốc độ nghe của truyện, dùng khi giữ theo thời gian nghe.
     * @param now Giờ hiện tại (mili-giây).
     * @return Kết quả của lượt tải.
     * @throws java.io.IOException Khi không ghi được vào máy, ví dụ hết chỗ.
     */
    internal suspend fun fill(
        novelId: String,
        pace: ListeningPace = ListeningPace(),
        now: Long = System.currentTimeMillis()
    ): OfflineFillResult {
        val kept = store.kept(novelId) ?: return OfflineFillResult.DONE
        val detail = detailFor(kept, now).getOrElse { return failureOf(it) }
        val wordCounts = detail.chapters.associate { it.chapterIndex to it.wordCount }
        val total = detail.totalChapters.takeIf { it > 0 } ?: detail.chapters.maxOfOrNull { it.chapterIndex } ?: 0
        val filled = kept.wantedChapters.map { wanted ->
            var last = wanted.last
            var listeningMs = 0L
            for (chapter in wanted.first.coerceAtLeast(1)..wanted.last.coerceAtMost(total)) {
                val wordCount = wordCounts[chapter] ?: 0
                if (store.chapter(novelId, chapter)?.wordCount != wordCount) {
                    val content = novels.fetchChapterContent(novelId, chapter).getOrElse { error ->
                        if ((error as? HttpException)?.code() == HTTP_NOT_FOUND) null else return failureOf(error)
                    }?.content
                    // Giọng đọc không qua được chương chưa dịch, nên giữ các chương sau nó cũng không nghe tới.
                    if (content.isNullOrBlank()) break
                    store.saveChapter(novelId, chapter, SavedChapter(wordCount, content))
                }
                if (kept.minutes <= 0 || chapter == wanted.first) continue
                // Chương đang nghe có thể sắp hết nên không tính vào thời gian cần giữ.
                listeningMs += store.listeningMs(novelId, chapter, pace) ?: 0L
                if (listeningMs >= kept.minutes * 60_000L) {
                    last = chapter
                    break
                }
            }
            wanted.first..last
        }
        store.dropPassedChapters(novelId, filled)
        return OfflineFillResult.DONE
    }

    /**
     * Lấy thông tin truyện, chỉ hỏi máy chủ khi bản đã lưu cũ hoặc người dùng vừa yêu cầu, vì mục lục truyện dài khá nặng.
     *
     * @param kept Lựa chọn giữ sẵn.
     * @param now Giờ hiện tại.
     * @return Thông tin truyện hoặc lỗi.
     */
    private suspend fun detailFor(kept: KeptNovel, now: Long): Result<OnlineNovelDetail> {
        val savedAt = store.detailSavedAt(kept.novelId)
        if (savedAt >= kept.refreshRequestedAt && now - savedAt in 0 until DETAIL_FRESH_MS) {
            store.detail(kept.novelId)?.let { return Result.success(it) }
        }
        return novels.fetchNovelDetail(kept.novelId).onSuccess(store::saveDetail)
    }

    private fun failureOf(error: Throwable) =
        if (isServerUnreachable(error)) OfflineFillResult.RETRY else OfflineFillResult.FAILED

    private companion object {
        const val DETAIL_FRESH_MS = 6 * 60 * 60_000L
        const val HTTP_NOT_FOUND = 404
    }
}
