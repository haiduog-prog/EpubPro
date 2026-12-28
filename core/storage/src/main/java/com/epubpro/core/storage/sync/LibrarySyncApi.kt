package com.epubpro.core.storage.sync

import com.epubpro.core.storage.network.SessionOwner
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Query
import retrofit2.http.Tag

/**
 * Một mục trên máy chủ.
 *
 * @property rawValue Nội dung đúng như máy chủ trả. Gson đọc `null` thành `JsonNull` và báo lỗi nếu khai báo là
 *   [JsonObject], nên phải nhận bằng kiểu chung rồi lấy qua [value].
 */
data class SyncItemDto(
    @SerializedName("kind") val kind: String,
    @SerializedName("item_id") val itemId: String,
    @SerializedName("value") val rawValue: JsonElement?,
    @SerializedName("version") val version: Int,
    @SerializedName("device_name") val deviceName: String?
) {
    /** Nội dung, `null` khi mục đã bị xóa. */
    val value: JsonObject? get() = rawValue as? JsonObject
}

/** Một trang thay đổi; gửi lại [cursor] để lấy phần sau đó. */
data class SyncPageDto(
    @SerializedName("items") val items: List<SyncItemDto>,
    @SerializedName("cursor") val cursor: Long,
    @SerializedName("has_more") val hasMore: Boolean
)

/** Một thay đổi trên máy này, kèm phiên bản máy đã thấy. */
data class SyncChangeDto(
    @SerializedName("kind") val kind: String,
    @SerializedName("item_id") val itemId: String,
    @SerializedName("base_version") val baseVersion: Int,
    @SerializedName("value") val value: JsonObject?
)

/** Các thay đổi của một máy. */
data class SyncPushDto(
    @SerializedName("device_id") val deviceId: String,
    @SerializedName("device_name") val deviceName: String,
    @SerializedName("changes") val changes: List<SyncChangeDto>
)

/**
 * Kết quả của một thay đổi, cùng thứ tự với lúc gửi.
 *
 * @property reason Lý do khi bị từ chối, `null` khi được nhận.
 */
data class SyncResultDto(
    @SerializedName("status") val status: String,
    @SerializedName("item") val item: SyncItemDto?,
    @SerializedName("reason") val reason: String? = null
) {
    companion object {
        const val SAVED = "saved"
        const val CONFLICT = "conflict"
    }
}

/** Kết quả một lượt gửi. */
data class SyncPushResultDto(@SerializedName("results") val results: List<SyncResultDto>)

/** API đồng bộ dữ liệu riêng giữa các máy, xem `docs/reader-device-sync-api.md` của máy chủ. */
interface LibrarySyncApi {
    /**
     * Lấy các mục đã đổi.
     *
     * @param after Con trỏ của lần trước, `0` để lấy tất cả.
     * @param owner Tài khoản của lượt đồng bộ; request không được gửi khi máy đã sang tài khoản khác.
     * @return Một trang thay đổi, cũ trước mới sau.
     */
    @GET("reader/me/sync")
    suspend fun pull(@Query("after") after: Long, @Tag owner: SessionOwner): SyncPageDto

    /**
     * Gửi các thay đổi của máy này.
     *
     * @param body JSON của [SyncPushDto], tạo bằng [syncPushBody].
     * @param owner Tài khoản của lượt đồng bộ; request không được gửi khi máy đã sang tài khoản khác.
     * @return Kết quả từng thay đổi.
     */
    @POST("reader/me/sync")
    suspend fun push(@Body body: RequestBody, @Tag owner: SessionOwner): SyncPushResultDto
}

private val syncGson: Gson = GsonBuilder().serializeNulls().create()

/**
 * Tạo nội dung gửi đi. Gson dùng chung của app bỏ qua trường `null`, còn máy chủ cần thấy `value: null` mới hiểu là xóa.
 *
 * @param push Các thay đổi.
 * @return Nội dung JSON.
 */
internal fun syncPushBody(push: SyncPushDto): RequestBody =
    syncGson.toJson(push).toRequestBody("application/json; charset=utf-8".toMediaType())
