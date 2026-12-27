package com.epubpro.core.storage.network

import com.google.gson.annotations.SerializedName
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.PUT
import retrofit2.http.Path

/**
 * DTO cấu hình hiển thị trình đọc trả về trong [ReaderStateResponseDto].
 *
 * @property theme Chủ đề giao diện đọc (ví dụ `day`, `night`, `sepia`).
 * @property fontSize Cỡ chữ hiển thị.
 * @property lineHeight Hệ số giãn dòng.
 * @property readingWidth Chiều rộng vùng đọc trên web.
 */
data class ReaderPreferencesDto(
    @SerializedName("theme") val theme: String? = null,
    @SerializedName("fontSize") val fontSize: Int? = null,
    @SerializedName("lineHeight") val lineHeight: Float? = null,
    @SerializedName("readingWidth") val readingWidth: Int? = null
)

/**
 * DTO một bản ghi tiến độ đọc của bộ truyện trong mảng `progress` của `GET /api/v1/reader/me/state`.
 *
 * @property novelId Mã định danh bộ truyện trên backend.
 * @property chapterIndex Số thứ tự chương đang đọc (1-based, >= 1).
 * @property scrollTop Vị trí cuộn hiện tại (>= 0), chỉ dùng khi không có mốc đoạn.
 * @property paragraphIndex Đoạn (đếm từ 0) đang nằm ở dòng đọc; `null` với bản ghi cũ chưa có mốc đoạn.
 * @property paragraphOffset Phần đoạn đã trôi qua dòng đọc (0..1); cùng có hoặc cùng `null` với [paragraphIndex].
 * @property updatedAt Mốc thời gian cập nhật dạng chuỗi ISO-8601 UTC.
 */
data class ReaderProgressItemDto(
    @SerializedName("novel_id") val novelId: String,
    @SerializedName("chapter_index") val chapterIndex: Int,
    @SerializedName("scroll_top") val scrollTop: Int = 0,
    @SerializedName("paragraph_index") val paragraphIndex: Int? = null,
    @SerializedName("paragraph_offset") val paragraphOffset: Double? = null,
    @SerializedName("updated_at") val updatedAt: String? = null
)

/**
 * DTO phản hồi tổng trạng thái đọc của người dùng hiện tại (`ReaderStateResponse`).
 *
 * @property userId Định danh người dùng (UUID trong `auth_accounts`).
 * @property preferences Tùy chọn giao diện đọc đồng bộ giữa các thiết bị.
 * @property localMigratedAt Thời điểm migrate dữ liệu local (ISO-8601) nếu có.
 * @property progress Danh sách tiến độ tất cả bộ truyện đã đọc, sắp xếp giảm dần theo `updated_at`.
 */
data class ReaderStateResponseDto(
    @SerializedName("user_id") val userId: String? = null,
    @SerializedName("preferences") val preferences: ReaderPreferencesDto? = null,
    @SerializedName("local_migrated_at") val localMigratedAt: String? = null,
    @SerializedName("progress") val progress: List<ReaderProgressItemDto> = emptyList()
)

/**
 * Request body cho API `PUT /api/v1/reader/me/progress/{novel_id}` (`ReaderProgressUpdatePayload`).
 *
 * @property chapterIndex Số thứ tự chương đang đọc (bắt buộc, >= 1).
 * @property scrollTop Vị trí cuộn hiện tại (mặc định 0, >= 0).
 * @property paragraphIndex Mốc đoạn (0..1 000 000). Bỏ trống (`null`, Gson không serialize) thì server xóa mốc cũ.
 * @property paragraphOffset Phần đoạn đã trôi qua dòng đọc (0..1), luôn gửi cùng [paragraphIndex].
 * @property ageSeconds Vị trí này được ghi cách đây bao nhiêu giây. Nhờ nó server bỏ qua vị trí cũ gửi muộn (máy
 *   vừa có mạng lại) thay vì đè lên chỗ mới hơn đọc ở máy khác. Dùng khoảng cách nên không phụ thuộc đồng hồ hai bên.
 */
data class ReaderProgressUpdatePayloadDto(
    @SerializedName("chapter_index") val chapterIndex: Int,
    @SerializedName("scroll_top") val scrollTop: Int = 0,
    @SerializedName("paragraph_index") val paragraphIndex: Int? = null,
    @SerializedName("paragraph_offset") val paragraphOffset: Double? = null,
    @SerializedName("age_seconds") val ageSeconds: Double? = null
)

/**
 * Retrofit Service Interface cho nhóm endpoint đồng bộ trạng thái đọc `/api/v1/reader/me/...`.
 *
 * Toàn bộ request tự động được gắn `Authorization: Bearer <access_token>` và làm mới token khi gặp 401
 * thông qua [NetworkModule].
 */
interface ReaderStateApiService {

    /**
     * Lấy toàn bộ trạng thái đọc của người dùng hiện tại (`GET /api/v1/reader/me/state`).
     *
     * @return [ReaderStateResponseDto] chứa preferences và mảng `progress` sắp xếp giảm dần theo `updated_at`.
     */
    @GET("reader/me/state")
    suspend fun getReaderState(): ReaderStateResponseDto

    /**
     * Cập nhật (upsert) tiến độ đọc cho một bộ truyện (`PUT /api/v1/reader/me/progress/{novel_id}`).
     *
     * @param novelId ID bộ truyện trên backend.
     * @param body Payload gồm `chapter_index` (>= 1), `scroll_top` (>= 0) và mốc đoạn nếu tính được.
     * @return [ReaderStateResponseDto] trạng thái mới nhất sau khi upsert.
     */
    @PUT("reader/me/progress/{novel_id}")
    suspend fun updateReadingProgress(
        @Path("novel_id") novelId: String,
        @Body body: ReaderProgressUpdatePayloadDto
    ): ReaderStateResponseDto
}
