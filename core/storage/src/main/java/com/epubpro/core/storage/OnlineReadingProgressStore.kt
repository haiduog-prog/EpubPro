package com.epubpro.core.storage

import android.content.Context
import com.epubpro.domain.model.OnlineReadingProgress
import com.epubpro.domain.repository.OnlineReadingProgressRepository
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Kho lưu trữ cục bộ tiến độ đọc cho các bộ truyện đọc trực tuyến (chưa tải file EPUB về máy).
 *
 * Bảo đảm `updatedAt` tăng đơn điệu cho từng `novelId` để cập nhật cũ hơn không ghi đè bản mới hơn.
 *
 * @param context Context ứng dụng để truy cập `SharedPreferences`.
 * @param gson Trình serialize/deserialize JSON.
 */
@Singleton
class OnlineReadingProgressStore @Inject constructor(
    @ApplicationContext context: Context,
    private val gson: Gson
) : OnlineReadingProgressRepository {

    private val preferences =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private val lock = Any()
    private val mapType = object : TypeToken<Map<String, OnlineReadingProgress>>() {}.type

    private val _progressMap = MutableStateFlow(readAllLocked())

    override fun observeAllProgress(): Flow<Map<String, OnlineReadingProgress>> =
        _progressMap.asStateFlow()

    override fun observeProgress(novelId: String): Flow<OnlineReadingProgress?> =
        _progressMap.map { it[novelId] }

    override suspend fun getProgress(novelId: String): OnlineReadingProgress? = synchronized(lock) {
        _progressMap.value[novelId]
    }

    override suspend fun saveProgress(progress: OnlineReadingProgress) = synchronized(lock) {
        if (progress.novelId.isBlank()) return@synchronized
        val current = _progressMap.value.toMutableMap()
        val previous = current[progress.novelId]
        val baseTimestamp = if (progress.updatedAt > 0L) progress.updatedAt else System.currentTimeMillis()
        val nextTimestamp = if (previous != null && baseTimestamp <= previous.updatedAt) {
            previous.updatedAt + 1L
        } else {
            baseTimestamp
        }
        val normalized = progress.copy(
            chapterNumber = progress.chapterNumber.coerceAtLeast(1),
            scrollTop = progress.scrollTop.coerceAtLeast(0),
            chapterProgress = progress.chapterProgress.coerceIn(0f, 1f),
            totalChapters = progress.totalChapters.coerceAtLeast(0),
            updatedAt = nextTimestamp
        )
        current[normalized.novelId] = normalized
        writeAllLocked(current)
        _progressMap.value = current.toMap()
    }

    /**
     * Xóa toàn bộ tiến độ đọc trực tuyến khỏi `SharedPreferences` (`online_reading_progress_prefs`)
     * và đưa luồng quan sát về rỗng.
     */
    override suspend fun clearAll() = synchronized(lock) {
        preferences.edit()
            .remove(KEY_PROGRESS_MAP)
            .apply()
        _progressMap.value = emptyMap()
    }

    private fun readAllLocked(): Map<String, OnlineReadingProgress> {
        val raw = preferences.getString(KEY_PROGRESS_MAP, null) ?: return emptyMap()
        return runCatching {
            gson.fromJson<Map<String, OnlineReadingProgress>>(raw, mapType).orEmpty()
        }.getOrDefault(emptyMap())
    }

    private fun writeAllLocked(map: Map<String, OnlineReadingProgress>) {
        preferences.edit()
            .putString(KEY_PROGRESS_MAP, gson.toJson(map))
            .apply()
    }

    private companion object {
        const val PREF_NAME = "online_reading_progress_prefs"
        const val KEY_PROGRESS_MAP = "online_progress_map_json"
    }
}
