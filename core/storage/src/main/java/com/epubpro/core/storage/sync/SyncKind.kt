package com.epubpro.core.storage.sync

import com.google.gson.JsonObject

/**
 * Dữ liệu của một loại đang có trên máy.
 *
 * @property values Nội dung theo mã mục.
 * @property covers Cho biết máy này có chỗ chứa mục đó không. Sách không có trên máy thì mục của nó không bị coi là
 *   đã xóa, và bản nhận được giữ lại cho tới khi có sách.
 */
class LocalItems(
    val values: Map<String, JsonObject>,
    val covers: (itemId: String) -> Boolean
)

/** Cách xử lý khi cả máy này và máy khác cùng đổi một mục. */
sealed interface MergeResult {
    /** Dùng bản của máy khác. */
    data object TakeRemote : MergeResult

    /**
     * Dùng bản đã gộp cho cả hai bên.
     *
     * @property value Nội dung đã gộp, `null` là xóa.
     */
    data class Merged(val value: JsonObject?) : MergeResult

    /** Giữ bản trên máy và gửi nó lên. */
    data object KeepLocal : MergeResult

    /** Giữ bản trên máy nhưng chưa gửi, chờ người dùng chọn hoặc sửa tiếp. */
    data object WaitForUser : MergeResult
}

/** Một loại dữ liệu được đồng bộ. */
interface SyncKind {
    /** Tên trên máy chủ; đổi tên là mất liên hệ với dữ liệu đã gửi. */
    val name: String

    /** `true` khi mục biến mất trên máy nghĩa là người dùng đã xóa và máy khác cũng phải xóa. */
    val sendsDeletions: Boolean

    /**
     * Đọc dữ liệu đang có trên máy.
     *
     * @return Dữ liệu hiện tại.
     * @throws Exception Khi không đọc được; loại này bị bỏ qua lượt đó. Không được trả về rỗng, vì sẽ bị hiểu là đã xóa.
     */
    suspend fun read(): LocalItems

    /**
     * Đưa một mục nhận được vào dữ liệu trên máy.
     *
     * @param itemId Mã mục.
     * @param value Nội dung, `null` là xóa.
     * @param deviceName Tên máy đã gửi.
     * @return `false` khi chưa thể áp dụng lúc này; bản trên máy được giữ và chưa gửi đi.
     */
    suspend fun apply(itemId: String, value: JsonObject?, deviceName: String): Boolean

    /**
     * Bổ sung bản sắp gửi trước khi nó thay trọn bản trên máy chủ. Chỉ cần khi bản trên máy có thể thiếu phần của máy
     * khác mà không phải do người dùng xóa.
     *
     * @param local Nội dung trên máy.
     * @param remote Bản mới nhất đã biết trên máy chủ, `null` khi chưa có.
     * @return Nội dung để gửi.
     */
    fun completeForSending(local: JsonObject, remote: JsonObject?): JsonObject = local

    /**
     * Gộp hai thay đổi đồng thời.
     *
     * @param itemId Mã mục.
     * @param base Nội dung ở lần đồng bộ trước, `null` khi chưa từng có chung.
     * @param local Nội dung trên máy này, `null` khi đã xóa.
     * @param remote Nội dung của máy khác, `null` khi đã xóa.
     * @param deviceName Tên máy khác.
     * @return Cách xử lý.
     */
    suspend fun merge(
        itemId: String,
        base: JsonObject?,
        local: JsonObject?,
        remote: JsonObject?,
        deviceName: String
    ): MergeResult
}
