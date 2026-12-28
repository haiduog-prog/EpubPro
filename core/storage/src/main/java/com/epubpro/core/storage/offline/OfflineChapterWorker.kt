package com.epubpro.core.storage.offline

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.epubpro.core.storage.BookVoiceProfileStore
import com.epubpro.core.storage.sync.SyncBooks
import com.epubpro.domain.model.ListeningPlace
import com.epubpro.domain.model.OnlineBookId
import com.epubpro.domain.model.OnlineNovelDetail
import com.epubpro.domain.model.OnlineNovelSummary
import com.epubpro.domain.repository.ListeningPlaceRepository
import com.epubpro.domain.repository.OfflineAmount
import com.epubpro.domain.repository.OfflineChapterKeeper
import com.epubpro.domain.repository.OfflineChapterPhase
import com.epubpro.domain.repository.OfflineChapters
import com.epubpro.domain.repository.OnlineReadingProgressRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Tải các chương giữ sẵn ở nền, kể cả khi app đã đóng. */
@HiltWorker
class OfflineChapterWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val downloader: OfflineChapterDownloader,
    private val voices: BookVoiceProfileStore
) : CoroutineWorker(appContext, workerParams) {
    /**
     * Tải một lượt cho một truyện.
     *
     * @return Kết quả cho WorkManager; quá số lần thử thì báo hỏng, lần mở chương sau sẽ tải lại.
     */
    override suspend fun doWork(): Result {
        val novelId = inputData.getString(KEY_NOVEL_ID) ?: return Result.failure()
        val result = try {
            downloader.fill(novelId, voices.paceFor(OnlineBookId.of(novelId)))
        } catch (error: IOException) {
            Log.w(TAG, "Không ghi được chương giữ sẵn", error)
            OfflineFillResult.FAILED
        }
        return when (result) {
            OfflineFillResult.DONE -> Result.success()
            OfflineFillResult.RETRY -> if (runAttemptCount >= MAX_RETRIES) Result.failure() else Result.retry()
            OfflineFillResult.FAILED -> Result.failure()
        }
    }

    internal companion object {
        const val KEY_NOVEL_ID = "novel_id"
        private const val TAG = "OfflineChapterWorker"
        private const val MAX_RETRIES = 5
    }
}

/** Giữ sẵn chương bằng [OfflineChapterStore] và [OfflineChapterWorker]. */
@Singleton
class OfflineChapterKeeperImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: OfflineChapterStore,
    private val voices: BookVoiceProfileStore,
    private val listeningPlaces: ListeningPlaceRepository,
    private val readingProgress: OnlineReadingProgressRepository
) : OfflineChapterKeeper {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val workManager get() = WorkManager.getInstance(context)

    override fun observe(novelId: String): Flow<OfflineChapters> {
        val bookId = OnlineBookId.of(novelId)
        return combine(
            store.changes,
            workManager.getWorkInfosForUniqueWorkFlow(workName(novelId)),
            voices.observeSettings(bookId),
            listeningPlaces.observe(bookId)
        ) { _, works, _, place ->
            val pace = voices.paceFor(bookId)
            val kept = store.kept(novelId) ?: return@combine OfflineChapters()
            // Tăng tốc độ thì số chương đang có không còn đủ giờ nữa.
            if (kept.minutes > 0 && kept.filledPace != pace.toString()) moveKept(novelId) { it }
            OfflineChapters(
                amount = kept.amount,
                savedChapters = store.savedChapters(novelId),
                phase = phaseOf(works.lastOrNull()?.state),
                listening = kept.currentChapter?.let { store.offlineListening(novelId, it, paragraphAt(novelId, it, kept, place), pace) }
            )
        }.distinctUntilChanged().flowOn(Dispatchers.IO)
    }

    /**
     * Tìm đoạn đang nghe hoặc đang đọc trong chương sẽ nghe tiếp, để không tính phần đã nghe.
     *
     * @param novelId Mã truyện.
     * @param chapter Chương sẽ nghe tiếp, đếm từ 1.
     * @param kept Lựa chọn giữ sẵn.
     * @param place Chỗ nghe đã lưu.
     * @return Số đoạn, `0` khi không rõ.
     */
    private suspend fun paragraphAt(novelId: String, chapter: Int, kept: KeptNovel, place: ListeningPlace?): Int {
        val paragraph = if (kept.isListeningLast) {
            place?.point?.takeIf { it.chapterIndex == chapter - 1 }?.paragraphIndex
        } else {
            readingProgress.getProgress(novelId)?.takeIf { it.chapterNumber == chapter }?.paragraphIndex
        }
        return paragraph ?: 0
    }

    override suspend fun setAmount(detail: OnlineNovelDetail, amount: OfflineAmount, currentChapter: Int) =
        withContext(Dispatchers.IO) {
            val novelId = detail.novelId
            if (amount == OfflineAmount.Off) {
                workManager.cancelUniqueWork(workName(novelId))
                store.remove(novelId)
                return@withContext
            }
            val place = listeningPlaces.get(OnlineBookId.of(novelId))?.takeUnless { it.isFinished }
            val readAt = readingProgress.getProgress(novelId)?.updatedAt ?: 0L
            val newerPlace = place?.takeIf { it.updatedAt > readAt }
            store.updateKept(novelId) { before ->
                (before ?: KeptNovel(novelId, 0)).copy(
                    count = (amount as? OfflineAmount.Chapters)?.count ?: 0,
                    minutes = (amount as? OfflineAmount.ListeningTime)?.minutes ?: 0,
                    readingChapter = currentChapter.coerceAtLeast(1),
                    listeningChapter = newerPlace?.let { it.point.chapterIndex + 1 } ?: before?.listeningChapter,
                    isListeningLast = newerPlace != null,
                    refreshRequestedAt = System.currentTimeMillis(),
                    filledPace = voices.paceFor(OnlineBookId.of(novelId)).toString()
                )
            }
            download(novelId)
        }

    override fun onChapterOpened(novelId: String, chapterNumber: Int, isListening: Boolean) {
        scope.launch {
            moveKept(novelId) {
                if (isListening) it.copy(listeningChapter = chapterNumber, isListeningLast = true)
                else it.copy(readingChapter = chapterNumber, isListeningLast = false)
            }
        }
    }

    /**
     * Sửa chỗ đang giữ rồi tải thêm nếu có gì đổi, kể cả khi chỉ có tốc độ nghe đổi.
     *
     * @param novelId Mã truyện.
     * @param change Tính lựa chọn mới.
     */
    private fun moveKept(novelId: String, change: (KeptNovel) -> KeptNovel) {
        var isMoved = false
        try {
            store.updateKept(novelId) { before ->
                val after = before?.let(change)?.copy(filledPace = voices.paceFor(OnlineBookId.of(novelId)).toString())
                isMoved = after != before
                after
            }
        } catch (error: IOException) {
            Log.w(TAG, "Không ghi được chỗ giữ sẵn", error)
        }
        if (isMoved) download(novelId)
    }

    override suspend fun keptNovels(): List<OnlineNovelSummary> = withContext(Dispatchers.IO) {
        store.novels().map {
            OnlineNovelSummary(
                novelId = it.novelId,
                title = it.title,
                author = it.author,
                coverUrl = it.coverUrl,
                totalChapters = it.totalChapters,
                translatedChapters = it.translatedChapters
            )
        }
    }

    /**
     * Hẹn một lượt tải khi có mạng, thay lượt cũ vì chỗ đang đọc đã khác. Các chương lượt cũ tải xong vẫn được dùng.
     *
     * @param novelId Mã truyện.
     */
    private fun download(novelId: String) {
        val request = OneTimeWorkRequestBuilder<OfflineChapterWorker>()
            .setInputData(workDataOf(OfflineChapterWorker.KEY_NOVEL_ID to novelId))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
            .build()
        workManager.enqueueUniqueWork(workName(novelId), ExistingWorkPolicy.REPLACE, request)
    }

    private fun phaseOf(state: WorkInfo.State?): OfflineChapterPhase = when (state) {
        WorkInfo.State.RUNNING -> OfflineChapterPhase.DOWNLOADING
        WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> OfflineChapterPhase.WAITING
        WorkInfo.State.FAILED -> OfflineChapterPhase.FAILED
        else -> OfflineChapterPhase.IDLE
    }

    private companion object {
        const val TAG = "OfflineChapterKeeper"

        fun workName(novelId: String) = "offline-chapters-" + SyncBooks.sha256(novelId)
    }
}
