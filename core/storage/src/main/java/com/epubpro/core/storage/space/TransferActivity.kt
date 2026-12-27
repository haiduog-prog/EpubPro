package com.epubpro.core.storage.space

import android.content.Context
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkQuery
import com.epubpro.core.storage.worker.EbookDownloadWorker
import com.epubpro.core.storage.worker.EpubImportWorker
import com.epubpro.core.storage.worker.LocalBookImportWorker
import com.epubpro.core.storage.worker.OnlineComicDownloadWorker
import com.epubpro.core.storage.worker.OnlineNovelDownloadWorker
import com.epubpro.core.storage.worker.ScannedBookImportWorker
import com.epubpro.core.storage.worker.WebNovelDownloadWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Cho biết app có đang tải, nhập, quét hay tải lên sách hay không, để không xóa file đang dùng.
 *
 * @param context Context của ứng dụng.
 */
open class TransferActivity @Inject constructor(@ApplicationContext private val context: Context) {

    /**
     * Hỏi WorkManager các việc chưa xong, tính cả việc đang chờ mạng hoặc chờ thử lại.
     *
     * @return `true` khi còn ít nhất một việc.
     */
    open suspend fun isBusy(): Boolean = withContext(Dispatchers.IO) {
        val unfinished = WorkQuery.fromStates(WorkInfo.State.RUNNING, WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED)
        WorkManager.getInstance(context).getWorkInfos(unfinished).get().any { info -> info.tags.any { it in WORKERS } }
    }

    private companion object {
        /** WorkManager tự gắn tên lớp của Worker vào thẻ của mỗi việc. */
        val WORKERS = listOf(
            EbookDownloadWorker::class,
            EpubImportWorker::class,
            LocalBookImportWorker::class,
            OnlineComicDownloadWorker::class,
            OnlineNovelDownloadWorker::class,
            ScannedBookImportWorker::class,
            WebNovelDownloadWorker::class
        ).map { it.java.name }.toSet()
    }
}
