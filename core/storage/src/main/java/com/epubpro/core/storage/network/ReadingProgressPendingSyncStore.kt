package com.epubpro.core.storage.network

import android.content.Context
import com.epubpro.domain.model.ReadingProgressSyncPayload
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Hàng đợi bền vững lưu các bản ghi tiến độ đọc đang chờ đẩy lên backend (khi offline, lỗi mạng
 * hoặc khi API backend chưa cấu hình).
 *
 * Mỗi đầu sách (`syncKey`) chỉ giữ duy nhất bản ghi mới nhất theo `updatedAt` (coalescing)
 * để tránh tích tụ hàng trăm yêu cầu cũ khi người dùng lật nhiều trang lúc ngoại tuyến.
 *
 * @param context Context ứng dụng để truy cập `SharedPreferences`.
 * @param gson Trình serialize/deserialize JSON.
 */
@Singleton
class ReadingProgressPendingSyncStore @Inject constructor(
    @ApplicationContext context: Context,
    private val gson: Gson
) {
    private val preferences =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private val lock = Any()
    private val mapType = object : TypeToken<Map<String, ReadingProgressSyncPayload>>() {}.type

    /**
     * Ghi đè bản ghi chờ đồng bộ cho `payload.syncKey` nếu nó mới hơn hoặc chưa tồn tại.
     *
     * @param payload Bản ghi tiến độ đọc đã chuẩn hóa.
     * @return Bản ghi thực sự được lưu trong hàng đợi (có thể giữ nguyên bản mới hơn nếu tồn tại).
     */
    fun upsert(payload: ReadingProgressSyncPayload): ReadingProgressSyncPayload = synchronized(lock) {
        val current = readAllLocked().toMutableMap()
        val existing = current[payload.syncKey]
        val winner = if (existing != null && existing.updatedAt > payload.updatedAt) {
            existing
        } else {
            payload
        }
        current[payload.syncKey] = winner
        writeAllLocked(current)
        winner
    }

    /**
     * Đọc bản ghi đang chờ đồng bộ của một đầu sách cụ thể.
     *
     * @param syncKey Khóa đầu sách.
     * @return [ReadingProgressSyncPayload] hoặc `null`.
     */
    fun get(syncKey: String): ReadingProgressSyncPayload? = synchronized(lock) {
        readAllLocked()[syncKey]
    }

    /**
     * Trả về toàn bộ các bản ghi đang chờ đồng bộ, sắp xếp từ cũ nhất đến mới nhất theo `updatedAt`.
     *
     * @return Danh sách [ReadingProgressSyncPayload] cần đẩy lên server.
     */
    fun getAll(): List<ReadingProgressSyncPayload> = synchronized(lock) {
        readAllLocked().values.sortedBy { it.updatedAt }
    }

    /**
     * Xóa bản ghi khỏi hàng đợi sau khi đẩy thành công lên backend, chỉ khi chưa có cập nhật cục bộ
     * mới hơn (`updatedAt > pushedUpdatedAt`) phát sinh trong lúc chờ phản hồi mạng.
     *
     * @param syncKey Khóa đầu sách vừa đẩy thành công.
     * @param pushedUpdatedAt Mốc `updatedAt` của bản ghi vừa được server chấp nhận.
     * @return `true` nếu đã xóa khỏi hàng đợi; `false` nếu đã có bản ghi mới hơn cần tiếp tục đồng bộ.
     */
    fun removeIfNotNewer(syncKey: String, pushedUpdatedAt: Long): Boolean = synchronized(lock) {
        val current = readAllLocked().toMutableMap()
        val existing = current[syncKey] ?: return@synchronized false
        if (existing.updatedAt > pushedUpdatedAt) {
            return@synchronized false
        }
        current.remove(syncKey)
        writeAllLocked(current)
        true
    }

    /**
     * Xóa toàn bộ hàng đợi đồng bộ.
     */
    fun clear() = synchronized(lock) {
        preferences.edit().remove(KEY_PENDING_QUEUE).apply()
    }

    private fun readAllLocked(): Map<String, ReadingProgressSyncPayload> {
        val raw = preferences.getString(KEY_PENDING_QUEUE, null) ?: return emptyMap()
        return runCatching {
            gson.fromJson<Map<String, ReadingProgressSyncPayload>>(raw, mapType).orEmpty()
        }.getOrDefault(emptyMap())
    }

    private fun writeAllLocked(map: Map<String, ReadingProgressSyncPayload>) {
        preferences.edit()
            .putString(KEY_PENDING_QUEUE, gson.toJson(map))
            .apply()
    }

    private companion object {
        const val PREF_NAME = "reading_progress_pending_sync_prefs"
        const val KEY_PENDING_QUEUE = "pending_sync_queue_json"
    }
}
