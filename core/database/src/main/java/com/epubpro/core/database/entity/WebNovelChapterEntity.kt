package com.epubpro.core.database.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Chương truyện web đã tải xong nhưng chưa gộp vào file EPUB của sách.
 *
 * Mỗi chương được ghi ngay khi tải xong nên không mất khi tác vụ bị hủy, mất mạng hoặc tiến trình bị dừng;
 * bản ghi bị xóa sau khi EPUB chứa chương đó đã được database tham chiếu.
 *
 * @property id Thứ tự tải, cũng là thứ tự chương.
 * @property bookId ID sách trong thư viện; xóa sách sẽ xóa theo các chương đang chờ.
 * @property title Tiêu đề chương.
 * @property content Các đoạn văn ngăn bằng ký tự xuống dòng.
 * @property sourceUrl URL trang nguồn, duy nhất trong một sách.
 */
@Entity(
    tableName = "web_novel_chapters",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["bookId", "sourceUrl"], unique = true)]
)
data class WebNovelChapterEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val bookId: String,
    val title: String,
    val content: String,
    val sourceUrl: String
)
