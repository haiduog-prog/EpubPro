package com.epubpro.core.storage.network

import com.epubpro.domain.model.ReadingProgressSyncPayload
import com.epubpro.domain.model.RemoteReadingProgress
import com.epubpro.domain.repository.ReadingProgressRemoteDataSource
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Triển khai giữ chỗ cho [ReadingProgressRemoteDataSource] trong thời gian chờ API đồng bộ tiến độ đọc
 * từ backend.
 *
 * Khi có spec API chính thức, tạo class Retrofit triển khai [ReadingProgressRemoteDataSource] và đổi
 * binding trong [NetworkBindModule]; toàn bộ logic debounce, hàng đợi offline, chuẩn hóa số chương và
 * đồng bộ từ EPUB Reader / TTS / Online Reader sẽ hoạt động ngay mà không cần sửa màn hình nào.
 */
@Singleton
class NoOpReadingProgressRemoteDataSource @Inject constructor() : ReadingProgressRemoteDataSource {

    override val isConfigured: Boolean = false

    override suspend fun pushProgress(payload: ReadingProgressSyncPayload): Result<Unit> {
        return Result.failure(
            UnsupportedOperationException("API đồng bộ tiến độ đọc backend chưa được cấu hình.")
        )
    }

    override suspend fun fetchProgress(onlineNovelId: String?): Result<List<RemoteReadingProgress>> {
        return Result.success(emptyList())
    }
}
