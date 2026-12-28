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
import com.epubpro.core.storage.sync.SyncBooks
import com.epubpro.domain.model.OnlineNovelDetail
import com.epubpro.domain.model.OnlineNovelSummary
import com.epubpro.domain.repository.OfflineChapterKeeper
import com.epubpro.domain.repository.OfflineChapterPhase
import com.epubpro.domain.repository.OfflineChapters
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
    private val downloader: OfflineChapterDownloader
) : CoroutineWorker(appContext, workerParams) {
    /**
     * Tải một lượt cho một truyện.
     *
     * @return Kết quả cho WorkManager; quá số lần thử thì báo hỏng, lần mở chương sau sẽ tải lại.
     */
    override suspend fun doWork(): Result {
        val novelId = inputData.getString(KEY_NOVEL_ID) ?: return Result.failure()
        val result = try {
            downloader.fill(novelId)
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
    private val store: OfflineChapterStore
) : OfflineChapterKeeper {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val workManager get() = WorkManager.getInstance(context)

    override fun observe(novelId: String): Flow<OfflineChapters> =
        combine(store.changes, workManager.getWorkInfosForUniqueWorkFlow(workName(novelId))) { _, works ->
            val kept = store.kept(novelId) ?: return@combine OfflineChapters()
            OfflineChapters(kept.count, store.savedChapters(novelId), phaseOf(works.lastOrNull()?.state))
        }.distinctUntilChanged().flowOn(Dispatchers.IO)

    override suspend fun setCount(detail: OnlineNovelDetail, count: Int, currentChapter: Int) =
        withContext(Dispatchers.IO) {
            if (count <= 0) {
                workManager.cancelUniqueWork(workName(detail.novelId))
                store.remove(detail.novelId)
                return@withContext
            }
            store.updateKept(detail.novelId) { before ->
                (before ?: KeptNovel(detail.novelId, count)).copy(
                    count = count,
                    readingChapter = currentChapter.coerceAtLeast(1),
                    refreshRequestedAt = System.currentTimeMillis()
                )
            }
            download(detail.novelId)
        }

    override fun onChapterOpened(novelId: String, chapterNumber: Int, isListening: Boolean) {
        scope.launch {
            var isMoved = false
            try {
                store.updateKept(novelId) { before ->
                    val after = if (isListening) before?.copy(listeningChapter = chapterNumber)
                    else before?.copy(readingChapter = chapterNumber)
                    isMoved = after != before
                    after
                }
            } catch (error: IOException) {
                Log.w(TAG, "Không ghi được chỗ giữ sẵn", error)
            }
            if (isMoved) download(novelId)
        }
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
