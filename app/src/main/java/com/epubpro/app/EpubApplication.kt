package com.epubpro.app

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Configuration
import androidx.work.WorkManager
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.epubpro.app.shortcut.BookShortcutManager
import com.epubpro.core.security.AppLockManager
import com.epubpro.core.storage.WebNovelLibrary
import com.epubpro.core.storage.WebNovelSiteAliasStore
import com.epubpro.core.storage.network.BackendImageOkHttpClient
import com.epubpro.core.storage.worker.WebNovelCoverBackfillScheduler
import com.epubpro.core.storage.space.StorageSpaceManager
import com.epubpro.domain.repository.LibrarySyncCoordinator
import com.epubpro.domain.repository.ReadingProgressSyncCoordinator
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import javax.inject.Inject

/**
 * Lớp Application chính của ứng dụng EpubPro, khởi tạo Hilt Dependency Injection, Coil [ImageLoader]
 * có hỗ trợ xác thực Bearer token cho ảnh từ backend và cấu hình WorkManager.
 */
@HiltAndroidApp
class EpubApplication : Application(), Configuration.Provider, ImageLoaderFactory {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var bookShortcutManager: BookShortcutManager

    @Inject
    lateinit var webNovelCoverBackfillScheduler: WebNovelCoverBackfillScheduler

    @Inject
    lateinit var webNovelLibrary: WebNovelLibrary

    @Inject
    lateinit var appLockManager: AppLockManager

    @Inject
    lateinit var webNovelSiteAliasStore: WebNovelSiteAliasStore

    @Inject
    @BackendImageOkHttpClient
    lateinit var backendImageOkHttpClient: OkHttpClient

    @Inject
    lateinit var readingProgressSyncCoordinator: ReadingProgressSyncCoordinator

    @Inject
    lateinit var librarySyncCoordinator: LibrarySyncCoordinator

    @Inject
    lateinit var storageSpaceManager: StorageSpaceManager

    private val applicationScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    override fun onCreate() {
        super.onCreate()
        // Nạp tên miền mới của các site truyện trước khi worker hoặc màn hình nào tải trang.
        webNovelSiteAliasStore.install()
        appLockManager.install()
        librarySyncCoordinator.start()
        observeAppForegroundForProgressSync()
        cleanupLegacyDriveSyncArtifacts()
        bookShortcutManager.startSync(applicationScope)
        runCatching { webNovelCoverBackfillScheduler.enqueue() }
        // Gộp các chương truyện web đã tải nhưng tiến trình bị dừng trước khi ghi vào EPUB.
        applicationScope.launch { runCatching { webNovelLibrary.publishLeftovers() } }
        applicationScope.launch {
            // Không giành ổ đĩa lúc app đang mở lên.
            delay(CACHE_TRIM_DELAY_MS)
            runCatching { storageSpaceManager.trimCache() }
        }
    }

    /**
     * Đăng ký lắng nghe vòng đời tiến trình (`ProcessLifecycleOwner.ON_START`) để mỗi khi ứng dụng
     * mở lên hoặc quay lại từ nền đều đẩy bù hàng đợi pending và kéo tiến độ mới nhất (có cooldown 30s);
     * lúc rời ứng dụng thì gửi nốt dữ liệu riêng vừa đổi.
     */
    private fun observeAppForegroundForProgressSync() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                readingProgressSyncCoordinator.syncOnAppForeground()
                librarySyncCoordinator.requestSync()
            }

            // Gửi nốt chỗ đọc vừa đổi trước khi hệ thống dừng tiến trình, để cầm máy kia lên là có.
            override fun onStop(owner: LifecycleOwner) = librarySyncCoordinator.sendPendingChanges()
        })
    }

    /**
     * Hủy unique work `epub-sync` còn tồn đọng trong WorkManager database và dọn sạch các file/DataStore
     * của tính năng đồng bộ Google Drive cũ đã được gỡ bỏ.
     */
    private fun cleanupLegacyDriveSyncArtifacts() {
        runCatching {
            WorkManager.getInstance(this).cancelUniqueWork(LEGACY_DRIVE_SYNC_WORK_NAME)
        }
        applicationScope.launch {
            runCatching {
                File(filesDir, "sync-rollback").deleteRecursively()
                File(filesDir, "datastore/epub_sync_state.preferences_pb").delete()
            }
        }
    }

    /**
     * Cung cấp [ImageLoader] mặc định cho Coil sử dụng [backendImageOkHttpClient], giúp tự động gắn header
     * `Authorization: Bearer` cho các ảnh lưu trên backend VPS mà không gắn token vào URL.
     *
     * @return [ImageLoader] cấu hình sẵn OkHttpClient an toàn.
     */
    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .okHttpClient { backendImageOkHttpClient }
            .build()
    }

    /**
     * Cung cấp cấu hình tùy chỉnh cho WorkManager với HiltWorkerFactory để hỗ trợ Dependency Injection trong Worker.
     */
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    private companion object {
        const val LEGACY_DRIVE_SYNC_WORK_NAME = "epub-sync"
        const val CACHE_TRIM_DELAY_MS = 30_000L
    }
}
