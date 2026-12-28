package com.epubpro.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.epubpro.core.database.entity.ReadRangeEntity
import com.epubpro.core.database.entity.StoryCheckEntity
import com.epubpro.core.database.entity.StoryQuestionEntity
import kotlinx.coroutines.flow.Flow

/** Truy cập phần đã đọc, lịch sử hỏi đáp và kết quả soát lỗi của từng sách. */
@Dao
interface StoryInsightDao {
    /**
     * @param bookId ID sách.
     * @return `true` khi sách còn trên kệ.
     */
    @Query("SELECT EXISTS(SELECT 1 FROM books WHERE id = :bookId)")
    suspend fun hasBook(bookId: String): Boolean

    /**
     * Đọc phần đã đọc của mọi chương.
     *
     * @param bookId ID sách.
     * @return Các dòng theo thứ tự chương.
     */
    @Query("SELECT * FROM read_ranges WHERE bookId = :bookId ORDER BY chapterIndex")
    suspend fun getReadRanges(bookId: String): List<ReadRangeEntity>

    /**
     * Đọc phần đã đọc của một chương.
     *
     * @param bookId ID sách.
     * @param chapterIndex Vị trí chương.
     * @return Dòng của chương, `null` khi chưa đọc.
     */
    @Query("SELECT * FROM read_ranges WHERE bookId = :bookId AND chapterIndex = :chapterIndex")
    suspend fun getReadRange(bookId: String, chapterIndex: Int): ReadRangeEntity?

    /**
     * Ghi đè phần đã đọc của các chương.
     *
     * @param rows Các dòng cần ghi.
     */
    @Upsert
    suspend fun saveReadRanges(rows: List<ReadRangeEntity>)

    /**
     * Xóa phần đã đọc của sách.
     *
     * @param bookId ID sách.
     */
    @Query("DELETE FROM read_ranges WHERE bookId = :bookId")
    suspend fun deleteReadRanges(bookId: String)

    /**
     * Sửa phần đã đọc của một chương trong một giao dịch, để trang đọc và giọng đọc ghi cùng lúc không đè nhau.
     *
     * @param bookId ID sách; không còn trên kệ thì không ghi.
     * @param chapterIndex Vị trí chương.
     * @param change Tính dòng mới từ dòng đang có; trả `null` để giữ nguyên.
     */
    @Transaction
    suspend fun updateReadRange(bookId: String, chapterIndex: Int, change: (ReadRangeEntity?) -> ReadRangeEntity?) {
        if (!hasBook(bookId)) return
        change(getReadRange(bookId, chapterIndex))?.let { saveReadRanges(listOf(it)) }
    }

    /**
     * Sửa phần đã đọc của nhiều chương trong một giao dịch.
     *
     * @param bookId ID sách; không còn trên kệ thì không ghi.
     * @param change Tính các dòng cần ghi từ các dòng đang có.
     */
    @Transaction
    suspend fun updateReadRanges(bookId: String, change: (List<ReadRangeEntity>) -> List<ReadRangeEntity>) {
        if (!hasBook(bookId)) return
        change(getReadRanges(bookId)).takeIf { it.isNotEmpty() }?.let { saveReadRanges(it) }
    }

    /**
     * Thay toàn bộ phần đã đọc của sách trong một giao dịch.
     *
     * @param bookId ID sách; không còn trên kệ thì không ghi.
     * @param rows Các dòng mới.
     */
    @Transaction
    suspend fun replaceReadRanges(bookId: String, rows: List<ReadRangeEntity>) {
        if (!hasBook(bookId)) return
        deleteReadRanges(bookId)
        saveReadRanges(rows)
    }

    /**
     * Theo dõi các câu đã hỏi.
     *
     * @param bookId ID sách.
     * @return Câu mới hỏi trước.
     */
    @Query("SELECT * FROM story_questions WHERE bookId = :bookId ORDER BY askedAt DESC, id DESC")
    fun observeQuestions(bookId: String): Flow<List<StoryQuestionEntity>>

    /**
     * Thêm một câu hỏi, hoặc ghi đè khi câu trả lời của AI về sau.
     *
     * @param question Dòng mới.
     * @return Mã dòng.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertQuestion(question: StoryQuestionEntity): Long

    /**
     * Chỉ giữ các câu hỏi mới nhất của sách.
     *
     * @param bookId ID sách.
     * @param keep Số câu giữ lại.
     */
    @Query(
        "DELETE FROM story_questions WHERE bookId = :bookId AND id NOT IN " +
            "(SELECT id FROM story_questions WHERE bookId = :bookId ORDER BY askedAt DESC, id DESC LIMIT :keep)"
    )
    suspend fun trimQuestions(bookId: String, keep: Int)

    /**
     * Xóa một câu hỏi.
     *
     * @param id Mã dòng.
     */
    @Query("DELETE FROM story_questions WHERE id = :id")
    suspend fun deleteQuestion(id: Long)

    /**
     * Xóa mọi câu hỏi của sách.
     *
     * @param bookId ID sách.
     */
    @Query("DELETE FROM story_questions WHERE bookId = :bookId")
    suspend fun clearQuestions(bookId: String)

    /**
     * Theo dõi kết quả soát lỗi.
     *
     * @param bookId ID sách.
     * @return Dòng hiện tại, `null` khi chưa soát.
     */
    @Query("SELECT * FROM story_checks WHERE bookId = :bookId")
    fun observeCheck(bookId: String): Flow<StoryCheckEntity?>

    /**
     * Đọc kết quả soát lỗi.
     *
     * @param bookId ID sách.
     * @return Dòng hiện tại, `null` khi chưa soát.
     */
    @Query("SELECT * FROM story_checks WHERE bookId = :bookId")
    suspend fun getCheck(bookId: String): StoryCheckEntity?

    /**
     * Ghi đè kết quả soát lỗi.
     *
     * @param check Dòng cần ghi.
     */
    @Upsert
    suspend fun upsertCheck(check: StoryCheckEntity)

    /**
     * Ghi kết quả soát nếu sách còn trên kệ.
     *
     * @param check Dòng cần ghi.
     */
    @Transaction
    suspend fun saveCheck(check: StoryCheckEntity) {
        if (hasBook(check.bookId)) upsertCheck(check)
    }
}
