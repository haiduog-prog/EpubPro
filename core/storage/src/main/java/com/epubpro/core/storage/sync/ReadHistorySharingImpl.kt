package com.epubpro.core.storage.sync

import com.epubpro.domain.repository.LibrarySyncCoordinator
import com.epubpro.domain.repository.LibrarySyncStatus
import com.epubpro.domain.repository.ReadHistorySharing
import com.epubpro.domain.repository.SharedReadHistory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** Dùng chung phần đã đọc qua [ReadShareSyncKind] và [ReadRangeSyncKind]. */
@Singleton
class ReadHistorySharingImpl @Inject constructor(
    private val books: SyncBooks,
    private val store: SharedReadStore,
    private val kind: ReadRangeSyncKind,
    private val coordinator: LibrarySyncCoordinator
) : ReadHistorySharing {
    override fun observe(bookId: String): Flow<SharedReadHistory?> {
        val isReady = coordinator.status
            .map { it is LibrarySyncStatus.Idle || it == LibrarySyncStatus.Syncing }.distinctUntilChanged()
        return combine(store.changes, isReady) { _, ready ->
            books.shelf().keyOf(bookId)?.let { key ->
                val isShared = store.choices()[key] == true
                SharedReadHistory(isShared, ready, if (isShared) kind.unmatchedCount(key, bookId) else 0)
            }
        }.flowOn(Dispatchers.IO)
    }

    override suspend fun setShared(bookId: String, isShared: Boolean) = withContext(Dispatchers.IO) {
        books.shelf().keyOf(bookId)?.let { store.choose(it, isShared) }
        // Kéo ngay phần của máy kia thay vì đợi lượt đồng bộ sau.
        coordinator.requestSync(isUserRequest = true)
    }
}
