package com.epubpro.core.database.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.epubpro.domain.model.BookPoint
import com.epubpro.domain.model.ListeningPlace

/**
 * Một mục đã biết trên máy chủ và bản tương ứng trên máy, để biết bên nào đã đổi từ lần đồng bộ trước.
 *
 * Nội dung là JSON. Thay đổi trên máy không cần hàng đợi riêng: dữ liệu hiện tại khác [localValue] nghĩa là có việc
 * phải gửi, kể cả khi app bị tắt giữa chừng.
 *
 * @property ownerId Tài khoản.
 * @property kind Loại dữ liệu.
 * @property itemId Mã mục trong loại đó.
 * @property version Phiên bản trên máy chủ, `0` khi chưa gửi thành công lần nào.
 * @property remoteValue Nội dung trên máy chủ, `null` khi đã xóa.
 * @property localValue Nội dung trên máy ngay sau lần đồng bộ trước, `null` khi lúc đó không có.
 * @property sendingValue Nội dung đang gửi mà chưa có trả lời; `"null"` là đang gửi lệnh xóa.
 * @property isApplied `false` khi bản trên máy chủ chưa được đưa vào dữ liệu trên máy.
 * @property deviceName Máy đã ghi [remoteValue].
 */
@Entity(tableName = "sync_items", primaryKeys = ["ownerId", "kind", "itemId"])
data class SyncItemEntity(
    val ownerId: String,
    val kind: String,
    val itemId: String,
    val version: Int,
    val remoteValue: String?,
    val localValue: String? = null,
    val sendingValue: String? = null,
    val isApplied: Boolean,
    val deviceName: String = ""
)

/**
 * Khóa nhận ra cùng một cuốn sách trên các máy. Tính một lần rồi giữ, vì nối thêm chương hay sửa sách làm đổi file.
 *
 * @property bookId ID sách trên máy này.
 * @property bookKey Khóa chung giữa các máy.
 */
@Entity(tableName = "sync_book_keys")
data class SyncBookKeyEntity(
    @PrimaryKey val bookId: String,
    val bookKey: String
)

/** Chỗ nghe trên máy khác đang chờ người dùng chọn. */
@Entity(tableName = "listening_offers")
data class ListeningOfferEntity(
    @PrimaryKey val bookId: String,
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val paragraphFraction: Float,
    val sentenceKey: String?,
    val bookProgress: Float,
    val totalChapters: Int,
    val updatedAt: Long,
    val deviceName: String
) {
    /**
     * Đổi sang model của domain.
     *
     * @return Chỗ nghe trên máy kia.
     */
    fun toPlace() = ListeningPlace(
        bookId = bookId,
        point = BookPoint(chapterIndex, paragraphIndex, paragraphFraction, sentenceKey),
        bookProgress = bookProgress,
        totalChapters = totalChapters,
        updatedAt = updatedAt
    )

    companion object {
        /**
         * Tạo từ chỗ nghe của máy khác.
         *
         * @param place Chỗ nghe, theo chương của sách trên máy này.
         * @param deviceName Tên máy kia.
         * @return Dòng của bảng `listening_offers`.
         */
        fun of(place: ListeningPlace, deviceName: String) = ListeningOfferEntity(
            bookId = place.bookId,
            chapterIndex = place.point.chapterIndex,
            paragraphIndex = place.point.paragraphIndex,
            paragraphFraction = place.point.paragraphFraction,
            sentenceKey = place.point.sentenceKey,
            bookProgress = place.bookProgress,
            totalChapters = place.totalChapters,
            updatedAt = place.updatedAt,
            deviceName = deviceName
        )
    }
}
