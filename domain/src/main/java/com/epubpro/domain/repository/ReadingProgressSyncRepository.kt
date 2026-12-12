package com.epubpro.domain.repository

import com.epubpro.domain.model.OnlineReadingProgress
import com.epubpro.domain.model.ReadingProgress
import com.epubpro.domain.model.ReadingProgressSyncPayload
import com.epubpro.domain.model.ReadingProgressSyncTrigger
import com.epubpro.domain.model.RemoteReadingProgress
import kotlinx.coroutines.flow.Flow

/**
 * Ngoại lệ đánh dấu backend từ chối vĩnh viễn một payload tiến độ đọc (ví dụ HTTP 404 không tìm thấy
 * bộ truyện/chương hoặc HTTP 422 dữ liệu không hợp lệ), để hàng đợi đồng bộ loại bỏ thay vì retry vô hạn.
 *
 * @property httpCode Mã trạng thái HTTP backend trả về (404, 422...).
 * @param message Mô tả nguyên nhân bị từ chối.
 */
class ReadingProgressPermanentRejectionException(
    val httpCode: Int,
    message: String
) : Exception(message)

/**
 * Cổng giao tiếp từ xa (Remote Data Source) cho API đồng bộ tiến độ đọc với backend.
 *
 * Khi backend cung cấp endpoint chính thức, chỉ cần triển khai interface này bằng Retrofit service
 * và bind vào Hilt thay thế cho bản `NoOpReadingProgressRemoteDataSource`.
 */
interface ReadingProgressRemoteDataSource {

    /**
     * `true` nếu endpoint đồng bộ tiến độ đọc trên backend đã được cấu hình sẵn sàng;
     * `false` khi đang ở chế độ chờ tích hợp API (mọi cập nhật vẫn được giữ an toàn trong hàng đợi pending).
     */
    val isConfigured: Boolean

    /**
     * Gửi một bản ghi tiến độ đọc đã chuẩn hóa lên backend.
     *
     * @param payload Dữ liệu tiến độ đọc với số chương 1-based chuẩn.
     * @return [Result] thành công hoặc lỗi mạng/HTTP.
     */
    suspend fun pushProgress(payload: ReadingProgressSyncPayload): Result<Unit>

    /**
     * Kéo danh sách tiến độ đọc của người dùng từ backend.
     *
     * @param onlineNovelId Truyền `null` để lấy toàn bộ tiến độ, hoặc ID truyện cụ thể để lọc.
     * @return [Result] chứa danh sách tiến độ đọc từ server.
     */
    suspend fun fetchProgress(onlineNovelId: String? = null): Result<List<RemoteReadingProgress>>
}

/**
 * Kho lưu trữ cục bộ tiến độ đọc cho truyện đọc trực tuyến (chưa tải file EPUB về máy).
 */
interface OnlineReadingProgressRepository {

    /**
     * Quan sát toàn bộ tiến độ đọc trực tuyến theo `novelId`.
     *
     * @return [Flow] ánh xạ `novelId` sang [OnlineReadingProgress].
     */
    fun observeAllProgress(): Flow<Map<String, OnlineReadingProgress>>

    /**
     * Quan sát tiến độ đọc trực tuyến của một bộ truyện cụ thể.
     *
     * @param novelId Mã định danh truyện trên backend.
     * @return [Flow] phát ra [OnlineReadingProgress] hoặc `null` nếu chưa từng đọc.
     */
    fun observeProgress(novelId: String): Flow<OnlineReadingProgress?>

    /**
     * Đọc ngay tiến độ đọc trực tuyến gần nhất của một bộ truyện.
     *
     * @param novelId Mã định danh truyện trên backend.
     * @return [OnlineReadingProgress] hoặc `null`.
     */
    suspend fun getProgress(novelId: String): OnlineReadingProgress?

    /**
     * Lưu tiến độ đọc trực tuyến xuống bộ nhớ cục bộ.
     *
     * @param progress Bản ghi tiến độ đọc trực tuyến mới nhất.
     */
    suspend fun saveProgress(progress: OnlineReadingProgress)

    /**
     * Xóa toàn bộ tiến độ đọc trực tuyến lưu cục bộ.
     *
     * Contract: sau khi hoàn tất, [observeAllProgress] phải phát ra map rỗng. Dùng khi đổi hoặc đăng xuất
     * tài khoản để tiến độ "Tiếp tục đọc" của tài khoản cũ không hiển thị cho tài khoản khác.
     */
    suspend fun clearAll()
}

/**
 * Bộ điều phối tập trung cho lưu trữ bền vững và đồng bộ tiến độ đọc trên phạm vi toàn ứng dụng
 * (Application-scoped, không bị hủy khi `ViewModel` đóng hoặc màn hình bị hủy).
 *
 * Dùng chung cho cả 3 nguồn: EPUB Reader, TTS chạy nền và Online Chapter Reader.
 */
interface ReadingProgressSyncCoordinator {

    /**
     * Ghi tiến độ đọc cục bộ của sách EPUB vào Room và xếp lịch đồng bộ lên backend trên scope toàn ứng dụng.
     *
     * Phù hợp gọi từ `flushPendingProgress()` hoặc `TtsChapterPlaybackCoordinator` để đảm bảo cả thao tác ghi
     * Room lẫn đẩy API không bao giờ bị hủy giữa chừng khi `ViewModel.onCleared()` chạy.
     *
     * @param localProgress Bản ghi tiến độ cục bộ lưu vào Room.
     * @param syncPayload Bản ghi tiến độ đã chuẩn hóa để đẩy lên backend.
     * @param trigger [ReadingProgressSyncTrigger.DEBOUNCED] khi lật trang hoặc [ReadingProgressSyncTrigger.IMMEDIATE] khi đổi chương/thoát màn hình.
     */
    fun persistLocalAndScheduleSync(
        localProgress: ReadingProgress,
        syncPayload: ReadingProgressSyncPayload,
        trigger: ReadingProgressSyncTrigger
    )

    /**
     * Lưu tiến độ đọc trực tuyến (truyện chưa tải EPUB) vào kho cục bộ và xếp lịch đồng bộ lên backend
     * trên scope toàn ứng dụng.
     *
     * @param onlineProgress Bản ghi tiến độ đọc trực tuyến.
     * @param syncPayload Bản ghi tiến độ đã chuẩn hóa để đẩy lên backend.
     * @param trigger [ReadingProgressSyncTrigger.DEBOUNCED] khi cuộn hoặc [ReadingProgressSyncTrigger.IMMEDIATE] khi mở/thoát chương.
     */
    fun persistOnlineAndScheduleSync(
        onlineProgress: OnlineReadingProgress,
        syncPayload: ReadingProgressSyncPayload,
        trigger: ReadingProgressSyncTrigger
    )

    /**
     * Chỉ xếp lịch đồng bộ một bản ghi tiến độ đọc đã lưu cục bộ trước đó.
     *
     * @param syncPayload Dữ liệu tiến độ đọc đã chuẩn hóa.
     * @param trigger Mức độ ưu tiên đẩy API.
     */
    fun scheduleSync(
        syncPayload: ReadingProgressSyncPayload,
        trigger: ReadingProgressSyncTrigger
    )

    /**
     * Chủ động đẩy toàn bộ các bản ghi tiến độ đọc đang chờ (`pending`) lên backend
     * (ví dụ sau khi đăng nhập thành công hoặc khi kết nối mạng trở lại).
     */
    fun flushPendingSync()

    /**
     * Lấy danh sách bản ghi tiến độ đang nằm trong hàng đợi chờ đồng bộ lên server.
     *
     * @return Danh sách [ReadingProgressSyncPayload] chưa được đồng bộ.
     */
    suspend fun getPendingSyncEntries(): List<ReadingProgressSyncPayload>

    /**
     * Đồng bộ khi ứng dụng mở lên hoặc quay lại từ nền (`ProcessLifecycleOwner.ON_START`):
     * đẩy bù hàng đợi pending và kéo tiến độ mới nhất từ server (tôn trọng cooldown 30 giây).
     */
    fun syncOnAppForeground()

    /**
     * Kéo tiến độ mới nhất từ server cho một bộ truyện cụ thể (nếu backend API đã cấu hình).
     *
     * @param onlineNovelId Mã định danh truyện trên backend.
     * @param force `true` để bỏ qua cooldown 30 giây và gọi trực tiếp backend; `false` để tận dụng cache gần nhất.
     * @return [RemoteReadingProgress] hoặc `null` nếu chưa có/chưa cấu hình API.
     */
    suspend fun pullProgressForNovel(
        onlineNovelId: String,
        force: Boolean = false
    ): RemoteReadingProgress?

    /**
     * Kéo toàn bộ tiến độ đọc của tài khoản đang đăng nhập từ server (nếu backend API đã cấu hình).
     *
     * @param force `true` để bỏ qua cooldown 30 giây (ví dụ khi người dùng kéo làm mới).
     * @return [Result] chứa danh sách tiến độ từ server.
     */
    suspend fun pullAllProgress(force: Boolean = false): Result<List<RemoteReadingProgress>>
}
