package com.epubpro.domain.repository

import com.epubpro.domain.model.BookPoint
import com.epubpro.domain.model.ListeningPlace
import kotlinx.coroutines.flow.Flow

/** Kho chỗ nghe dở của từng sách, tách khỏi chỗ đọc. */
interface ListeningPlaceRepository {

    /**
     * Theo dõi chỗ nghe của một sách.
     *
     * @param bookId ID sách.
     * @return Chỗ nghe hiện tại rồi mỗi lần đổi; `null` khi chưa nghe lần nào.
     */
    fun observe(bookId: String): Flow<ListeningPlace?>

    /**
     * Theo dõi chỗ nghe của mọi sách.
     *
     * @return Danh sách chỗ nghe, không theo thứ tự nào.
     */
    fun observeAll(): Flow<List<ListeningPlace>>

    /**
     * Đọc chỗ nghe của một sách.
     *
     * @param bookId ID sách.
     * @return Chỗ nghe, hoặc `null` khi chưa nghe lần nào.
     */
    suspend fun get(bookId: String): ListeningPlace?

    /**
     * Ghi chỗ nghe, thay chỗ cũ của sách; sách trên kệ cũng được tính là vừa mở.
     *
     * @param place Chỗ nghe mới, gồm cả [ListeningPlace.sleepTimerStart].
     */
    suspend fun save(place: ListeningPlace)

    /**
     * Ghi hoặc bỏ chỗ bật hẹn giờ mà không đụng tới chỗ nghe.
     *
     * @param bookId ID sách; chưa có chỗ nghe thì không làm gì.
     * @param start Chỗ bật hẹn giờ, `null` để bỏ.
     */
    suspend fun setSleepTimerStart(bookId: String, start: BookPoint?)

    /**
     * Xóa chỗ nghe khi sách bị xóa.
     *
     * @param bookId ID sách.
     */
    suspend fun delete(bookId: String)
}
