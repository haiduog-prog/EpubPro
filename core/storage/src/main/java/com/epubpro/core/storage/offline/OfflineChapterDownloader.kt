package com.epubpro.core.storage.offline

import com.epubpro.core.storage.network.OnlineNovelRepositoryImpl
import com.epubpro.core.storage.network.isServerUnreachable
import com.epubpro.domain.model.ListeningPace
import com.epubpro.domain.model.OnlineNovelDetail
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
     * Tải những chương còn thiếu hoặc có số chữ khác trên máy chủ, xóa các chương đã qua, rồi tải lại các chương cũ hơn
     * lần người dùng yêu cầu kiểm tra gần nhất: bản dịch được sửa có thể giữ nguyên số chữ.
     *
     * Lượt bị thay giữa chừng, đổi chỗ đọc hay đổi tài khoản thì dừng mà không xóa gì.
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
        val owner = store.currentOwner()
        val kept = store.kept(novelId, owner) ?: return OfflineFillResult.DONE
        val detail = detailFor(kept, owner, now).getOrElse { return failureOf(it) }
        val wordCounts = detail.chapters.associate { it.chapterIndex to it.wordCount }
        val total = detail.totalChapters.takeIf { it > 0 } ?: detail.chapters.maxOfOrNull { it.chapterIndex } ?: 0
        val fetched = HashSet<Int>()
        val filled = kept.wantedChapters.map { wanted ->
            var last = wanted.last
            var listeningMs = 0L
            for (chapter in wanted.first.coerceAtLeast(1)..wanted.last.coerceAtMost(total)) {
                // Các chương đã có sẵn không gọi mạng nên không có chỗ nào khác để nhận ra lượt này đã bị hủy.
                currentCoroutineContext().ensureActive()
                if (store.currentOwner() != owner) return OfflineFillResult.DONE
                val wordCount = wordCounts[chapter] ?: 0
                if (store.chapter(novelId, chapter, owner)?.wordCount != wordCount) {
                    val content = contentOf(novelId, chapter).getOrElse { return failureOf(it) }
                    // Giọng đọc không qua được chương chưa dịch, nên giữ các chương sau nó cũng không nghe tới.
                    if (content.isNullOrBlank()) break
                    store.saveChapter(novelId, chapter, SavedChapter(wordCount, content), owner)
                    fetched += chapter
                }
                if (kept.minutes <= 0 || chapter == wanted.first) continue
                // Chương đang nghe có thể sắp hết nên không tính vào thời gian cần giữ.
                listeningMs += store.listeningMs(novelId, chapter, pace, owner) ?: 0L
                if (listeningMs >= kept.minutes * 60_000L) {
                    last = chapter
                    break
                }
            }
            wanted.first..last
        }
        currentCoroutineContext().ensureActive()
        store.dropPassedChapters(kept, owner, filled)
        val stale = filled.flatten().distinct().filter { chapter ->
            chapter !in fetched && store.chapterSavedAt(novelId, chapter, owner) in 1 until kept.refreshRequestedAt
        }
        for (chapter in stale) {
            if (store.currentOwner() != owner) return OfflineFillResult.DONE
            val content = contentOf(novelId, chapter).getOrElse { return failureOf(it) }
            // Máy chủ tạm không còn bản đọc thì giữ bản đang có.
            if (!content.isNullOrBlank()) {
                store.saveChapter(novelId, chapter, SavedChapter(wordCounts[chapter] ?: 0, content), owner)
            }
        }
        return OfflineFillResult.DONE
    }

    /**
     * Lấy chữ của một chương từ máy chủ.
     *
     * @param novelId Mã truyện.
     * @param chapter Số chương.
     * @return Chữ của chương, `null` khi chương chưa có bản đọc; hoặc lỗi.
     */
    private suspend fun contentOf(novelId: String, chapter: Int): Result<String?> {
        val result = novels.fetchChapterContent(novelId, chapter)
        if ((result.exceptionOrNull() as? HttpException)?.code() == HTTP_NOT_FOUND) return Result.success(null)
        return result.map { it.content }
    }

    /**
     * Lấy thông tin truyện, chỉ hỏi máy chủ khi bản đã lưu cũ hoặc người dùng vừa yêu cầu, vì mục lục truyện dài khá nặng.
     *
     * @param kept Lựa chọn giữ sẵn.
     * @param owner Chủ lúc bắt đầu lượt tải; chỉ đọc và ghi trong kho của người này.
     * @param now Giờ hiện tại.
     * @return Thông tin truyện hoặc lỗi.
     */
    private suspend fun detailFor(kept: KeptNovel, owner: String, now: Long): Result<OnlineNovelDetail> {
        val savedAt = store.detailSavedAt(kept.novelId, owner)
        if (savedAt >= kept.refreshRequestedAt && now - savedAt in 0 until DETAIL_FRESH_MS) {
            store.detail(kept.novelId, owner)?.let { return Result.success(it) }
        }
        return novels.fetchNovelDetail(kept.novelId).onSuccess {
            currentCoroutineContext().ensureActive()
            store.saveDetail(it, owner)
        }
    }

    private fun failureOf(error: Throwable) =
        if (isServerUnreachable(error)) OfflineFillResult.RETRY else OfflineFillResult.FAILED

    private companion object {
        const val DETAIL_FRESH_MS = 6 * 60 * 60_000L
        const val HTTP_NOT_FOUND = 404
    }
}
