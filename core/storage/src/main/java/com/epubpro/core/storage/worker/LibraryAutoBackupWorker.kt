package com.epubpro.core.storage.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.epubpro.core.storage.backup.LibraryAutoBackup
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/** Chạy lượt tự sao lưu thư viện hằng tuần. */
@HiltWorker
class LibraryAutoBackupWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val autoBackup: LibraryAutoBackup
) : CoroutineWorker(appContext, workerParams) {
    /**
     * Sao lưu một bản; chưa được thì thử lại vài lần rồi đợi tới tuần sau.
     *
     * @return Thành công, hoặc yêu cầu thử lại.
     */
    override suspend fun doWork(): Result =
        if (autoBackup.run() || runAttemptCount >= MAX_RETRIES) Result.success() else Result.retry()

    private companion object {
        const val MAX_RETRIES = 3
    }
}
