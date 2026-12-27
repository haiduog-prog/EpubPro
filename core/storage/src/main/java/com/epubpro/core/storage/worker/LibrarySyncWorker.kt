package com.epubpro.core.storage.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.epubpro.core.storage.sync.LibrarySyncManager
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Đồng bộ nốt phần chưa gửi được khi có mạng lại, kể cả khi app đã đóng. */
@HiltWorker
class LibrarySyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val manager: LibrarySyncManager
) : CoroutineWorker(appContext, workerParams) {
    /**
     * Đồng bộ một lượt.
     *
     * @return Thành công, hoặc yêu cầu thử lại; quá số lần thì đợi lần mở app sau.
     */
    override suspend fun doWork(): Result =
        if (manager.syncNow() || runAttemptCount >= MAX_RETRIES) Result.success() else Result.retry()

    private companion object {
        const val MAX_RETRIES = 5
    }
}

/** Hẹn [LibrarySyncWorker]. */
@Singleton
class LibrarySyncScheduler @Inject constructor(@ApplicationContext private val context: Context) {
    /** Hẹn một lượt đồng bộ khi có mạng. Đang có lượt chờ thì giữ lượt đó. */
    fun retryWhenOnline() {
        val request = OneTimeWorkRequestBuilder<LibrarySyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(1, TimeUnit.MINUTES)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, request)
    }

    private companion object {
        const val WORK_NAME = "library-sync"
    }
}
