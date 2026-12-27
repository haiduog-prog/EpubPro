package com.epubpro.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.epubpro.core.database.entity.ListeningPlaceEntity
import kotlinx.coroutines.flow.Flow

/** Truy cập chỗ nghe dở của từng sách. */
@Dao
interface ListeningPlaceDao {
    /**
     * Theo dõi chỗ nghe của một sách.
     *
     * @param bookId ID sách.
     * @return Dòng hiện tại rồi mỗi lần đổi, `null` khi chưa có.
     */
    @Query("SELECT * FROM listening_places WHERE bookId = :bookId")
    fun observe(bookId: String): Flow<ListeningPlaceEntity?>

    /**
     * Theo dõi chỗ nghe của mọi sách.
     *
     * @return Toàn bộ bảng.
     */
    @Query("SELECT * FROM listening_places")
    fun observeAll(): Flow<List<ListeningPlaceEntity>>

    /**
     * Đọc chỗ nghe của một sách.
     *
     * @param bookId ID sách.
     * @return Dòng của sách, `null` khi chưa có.
     */
    @Query("SELECT * FROM listening_places WHERE bookId = :bookId")
    suspend fun get(bookId: String): ListeningPlaceEntity?

    /**
     * Ghi đè chỗ nghe của sách.
     *
     * @param place Dòng cần ghi.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(place: ListeningPlaceEntity)

    /**
     * Ghi chỗ nghe và đưa sách lên đầu kệ trong cùng một giao dịch.
     *
     * @param place Dòng cần ghi.
     */
    @Transaction
    suspend fun saveAndTouchBook(place: ListeningPlaceEntity) {
        upsert(place)
        touchBook(place.bookId, place.updatedAt)
    }

    /**
     * Đánh dấu sách vừa được mở; không bao giờ lùi thời điểm đang có.
     *
     * @param bookId ID sách; truyện online không có trên kệ thì không đổi gì.
     * @param at Thời điểm (epoch ms).
     */
    @Query("UPDATE books SET lastReadAt = :at WHERE id = :bookId AND lastReadAt < :at")
    suspend fun touchBook(bookId: String, at: Long)

    /**
     * Ghi hoặc bỏ chỗ bật hẹn giờ.
     *
     * @param bookId ID sách.
     * @param chapterIndex Chương, `null` để bỏ.
     * @param paragraphIndex Đoạn, `null` để bỏ.
     * @param paragraphFraction Phần đoạn, `null` để bỏ.
     */
    @Query(
        "UPDATE listening_places SET timerChapterIndex = :chapterIndex, timerParagraphIndex = :paragraphIndex, " +
            "timerParagraphFraction = :paragraphFraction WHERE bookId = :bookId"
    )
    suspend fun setTimerStart(bookId: String, chapterIndex: Int?, paragraphIndex: Int?, paragraphFraction: Float?)

    /**
     * Xóa chỗ nghe của sách.
     *
     * @param bookId ID sách.
     */
    @Query("DELETE FROM listening_places WHERE bookId = :bookId")
    suspend fun delete(bookId: String)
}
