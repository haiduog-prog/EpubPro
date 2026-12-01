package com.epubpro.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.epubpro.core.database.entity.WebNovelChapterEntity

/** Truy cập các chương truyện web đã tải, đang chờ gộp vào EPUB. */
@Dao
interface WebNovelChapterDao {
    /**
     * Ghi một chương vừa tải; bỏ qua nếu URL đã có trong hàng chờ của sách.
     *
     * @param chapter Chương cần ghi.
     * @return ID bản ghi, hoặc -1 nếu chương đã tồn tại.
     * @throws android.database.sqlite.SQLiteConstraintException Nếu sách đã bị xóa khỏi thư viện.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(chapter: WebNovelChapterEntity): Long

    /**
     * Đọc các chương đang chờ của một sách theo thứ tự tải.
     *
     * @param bookId ID sách.
     * @return Danh sách chương, rỗng nếu không có.
     */
    @Query("SELECT * FROM web_novel_chapters WHERE bookId = :bookId ORDER BY id")
    suspend fun getPending(bookId: String): List<WebNovelChapterEntity>

    /**
     * Đếm số chương đang chờ của một sách.
     *
     * @param bookId ID sách.
     * @return Số chương.
     */
    @Query("SELECT COUNT(*) FROM web_novel_chapters WHERE bookId = :bookId")
    suspend fun countPending(bookId: String): Int

    /**
     * Lấy ID các sách còn chương chưa gộp, để phục hồi sau khi tiến trình bị dừng.
     *
     * @return Danh sách ID sách.
     */
    @Query("SELECT DISTINCT bookId FROM web_novel_chapters")
    suspend fun getBooksWithPending(): List<String>

    /**
     * Tìm sách đang có chương chờ gộp với URL này.
     *
     * @param sourceUrl URL chương.
     * @return ID sách, hoặc null nếu không có.
     */
    @Query("SELECT bookId FROM web_novel_chapters WHERE sourceUrl = :sourceUrl LIMIT 1")
    suspend fun findBookByPendingUrl(sourceUrl: String): String?

    /**
     * Xóa các chương đã được gộp vào EPUB.
     *
     * @param bookId ID sách.
     * @param lastId ID chương cuối đã gộp; chương tải sau đó được giữ lại.
     */
    @Query("DELETE FROM web_novel_chapters WHERE bookId = :bookId AND id <= :lastId")
    suspend fun deleteUpTo(bookId: String, lastId: Long)
}
