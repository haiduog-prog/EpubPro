package com.epubpro.core.database.dao

import androidx.room.*
import com.epubpro.core.database.entity.*
import kotlinx.coroutines.flow.Flow

@Dao
interface BookDao {
    @Query("SELECT * FROM books ORDER BY lastReadAt DESC")
    fun getAllBooks(): Flow<List<BookEntity>>

    @Query("SELECT * FROM books WHERE id = :id")
    suspend fun getBookById(id: String): BookEntity?

    /**
     * Đọc danh sách sách hiện tại cho một snapshot đồng bộ.
     *
     * @return Các sách trong thư viện tại thời điểm truy vấn.
     */
    @Query("SELECT * FROM books")
    suspend fun getAllBooksDirect(): List<BookEntity>

    /**
     * Thêm mới hoặc cập nhật metadata sách tại chỗ mà không xóa bản ghi cũ,
     * tránh kích hoạt `ON DELETE CASCADE` lên các bảng phụ thuộc như `ai_rules` và `ai_chapter_cache`.
     *
     * @param book Thông tin sách cần lưu.
     */
    @Upsert
    suspend fun insertBook(book: BookEntity)

    /**
     * Cập nhật bản ghi sẵn có, giữ các quan hệ phụ thuộc thay vì REPLACE xóa bản ghi cũ.
     *
     * @param book Metadata mới với ID nội bộ giữ nguyên.
     * @return Số bản ghi đã cập nhật.
     */
    @Update
    suspend fun updateBook(book: BookEntity): Int

    @Query("DELETE FROM books WHERE id = :id")
    suspend fun deleteBookRecord(id: String)

    @Query("DELETE FROM reading_progress WHERE bookId = :bookId")
    suspend fun deleteReadingProgressByBookId(bookId: String)

    @Query("DELETE FROM bookmarks WHERE bookId = :bookId")
    suspend fun deleteBookmarksByBookId(bookId: String)

    @Query("DELETE FROM highlights WHERE bookId = :bookId")
    suspend fun deleteHighlightsByBookId(bookId: String)

    /**
     * Xóa chỉ mục tìm kiếm toàn văn của một sách. Bảng FTS không có khóa ngoại nên không tự xóa theo `books`.
     *
     * @param bookId Mã định danh sách cần xóa chỉ mục.
     */
    @Query("DELETE FROM book_search_fts WHERE bookId = :bookId")
    suspend fun deleteSearchIndexByBookId(bookId: String)

    /**
     * Xóa bản ghi sách cùng toàn bộ dữ liệu phụ thuộc (`reading_progress`, `bookmarks`, `highlights`,
     * chỉ mục `book_search_fts`) trong một transaction.
     *
     * @param id Mã định danh sách cần xóa.
     */
    @Transaction
    suspend fun deleteBook(id: String) {
        deleteReadingProgressByBookId(id)
        deleteBookmarksByBookId(id)
        deleteHighlightsByBookId(id)
        deleteSearchIndexByBookId(id)
        deleteBookRecord(id)
    }

    @Query("UPDATE books SET lastReadAt = :timestamp WHERE id = :id")
    suspend fun updateLastRead(id: String, timestamp: Long)

    /**
     * Cập nhật cover khi bản ghi chưa có cover và vẫn trỏ tới file EPUB cũ.
     *
     * @param id Định danh sách.
     * @param filePath Đường dẫn file EPUB cần đối chiếu.
     * @param coverPath Đường dẫn cover mới.
     * @return Số bản ghi được cập nhật.
     */
    @Query("UPDATE books SET coverPath = :coverPath WHERE id = :id AND filePath = :filePath AND (coverPath IS NULL OR coverPath = '')")
    suspend fun updateCoverPathIfMissing(id: String, filePath: String, coverPath: String): Int

    /**
     * Đổi thông tin hiển thị của sách, không đụng tới file và tiến độ đọc.
     *
     * @param id Định danh sách.
     * @param title Tên sách mới.
     * @param author Tác giả mới, rỗng nếu không rõ.
     * @param coverPath Đường dẫn bìa mới, `null` nếu không có bìa.
     */
    @Query("UPDATE books SET title = :title, author = :author, coverPath = :coverPath WHERE id = :id")
    suspend fun updateDetails(id: String, title: String, author: String, coverPath: String?)

    /**
     * Cập nhật `onlineNovelId` cho sách cục bộ sau khi upload lên VPS thành công.
     *
     * @param id Định danh sách cục bộ.
     * @param onlineNovelId Mã định danh truyện trên backend.
     * @return Số bản ghi đã được cập nhật.
     */
    @Query("UPDATE books SET onlineNovelId = :onlineNovelId WHERE id = :id")
    suspend fun updateOnlineNovelId(id: String, onlineNovelId: String): Int

    @Query("SELECT * FROM reading_progress WHERE bookId = :bookId")
    fun getReadingProgress(bookId: String): Flow<ReadingProgressEntity?>

    @Query("SELECT * FROM reading_progress")
    fun getAllReadingProgress(): Flow<List<ReadingProgressEntity>>

    /**
     * Đọc mọi tiến độ hiện tại để ghép với metadata sách trước khi sync.
     *
     * @return Các bản ghi tiến độ hiện có.
     */
    @Query("SELECT * FROM reading_progress")
    suspend fun getAllReadingProgressDirect(): List<ReadingProgressEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveReadingProgress(progress: ReadingProgressEntity)

    /**
     * Lưu tiến độ và thời điểm đọc gần nhất nguyên tử, giữ timestamp tăng đơn điệu theo truyện.
     *
     * @param progress Tiến độ mới với `updatedAt` đã được thiết lập.
     */
    @Transaction
    suspend fun saveProgressAndLastRead(progress: ReadingProgressEntity) {
        val previous = getReadingProgressDirect(progress.bookId)
        val baseTimestamp = if (progress.updatedAt > 0L) progress.updatedAt else System.currentTimeMillis()
        val nextTimestamp = maxOf(
            baseTimestamp,
            if (previous?.updatedAt == Long.MAX_VALUE) Long.MAX_VALUE else (previous?.updatedAt ?: 0L) + 1L
        )
        val updatedProgress = progress.copy(updatedAt = nextTimestamp)
        saveReadingProgress(updatedProgress)
        updateLastRead(updatedProgress.bookId, nextTimestamp)
    }

    @Query("""
        SELECT books.* FROM books
        LEFT JOIN reading_progress ON reading_progress.bookId = books.id
        LEFT JOIN listening_places ON listening_places.bookId = books.id
        WHERE books.lastReadAt > 0
            AND (reading_progress.bookId IS NOT NULL OR listening_places.bookId IS NOT NULL)
            AND COALESCE(reading_progress.progressPercentage, 0) < 1.0
            AND COALESCE(listening_places.bookProgress, 0) < 1.0
        ORDER BY books.lastReadAt DESC
        LIMIT 1
    """)
    suspend fun getLatestReadBook(): BookEntity?

    @Query("SELECT * FROM reading_progress WHERE bookId = :bookId LIMIT 1")
    suspend fun getReadingProgressDirect(bookId: String): ReadingProgressEntity?
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks WHERE bookId = :bookId ORDER BY createdAt DESC")
    fun getBookmarksForBook(bookId: String): Flow<List<BookmarkEntity>>

    /**
     * Theo dõi dấu trang của mọi sách, mới nhất trước, cho màn hình tổng hợp mở từ thư viện.
     *
     * @return Luồng danh sách dấu trang; rỗng khi chưa lưu dấu trang nào.
     */
    @Query("SELECT * FROM bookmarks ORDER BY createdAt DESC")
    fun getAllBookmarks(): Flow<List<BookmarkEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addBookmark(bookmark: BookmarkEntity)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun deleteBookmark(id: String)

    @Query("SELECT * FROM highlights WHERE bookId = :bookId ORDER BY createdAt DESC")
    fun getHighlightsForBook(bookId: String): Flow<List<HighlightEntity>>

    /**
     * Theo dõi highlight của mọi sách, mới nhất trước, cho màn hình tổng hợp mở từ thư viện.
     *
     * @return Luồng danh sách highlight; rỗng khi chưa có highlight nào.
     */
    @Query("SELECT * FROM highlights ORDER BY createdAt DESC")
    fun getAllHighlights(): Flow<List<HighlightEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addHighlight(highlight: HighlightEntity)

    @Query("DELETE FROM highlights WHERE id = :id")
    suspend fun deleteHighlight(id: String)
}

/** Vị trí một chương trong chỉ mục tìm kiếm. */
data class IndexedChapterRow(
    val rowId: Long,
    val chapterIndex: String
)

/** Một phần nội dung chương đọc từ chỉ mục tìm kiếm. */
data class IndexedChapterText(
    val rowId: Long,
    val chapterTitle: String,
    val text: String
)

@Dao
interface SearchDao {
    /**
     * Liệt kê các chương của sách trong chỉ mục.
     *
     * @param bookId ID sách.
     * @return Các chương, chưa sắp theo thứ tự.
     */
    @Query("SELECT rowid AS rowId, chapterIndex FROM book_search_fts WHERE bookId = :bookId")
    suspend fun getIndexedChapters(bookId: String): List<IndexedChapterRow>

    /**
     * Đọc một phần nội dung của các chương. Đọc theo phần vì mỗi dòng trả về không được vượt CursorWindow (2MB).
     *
     * @param rowIds Các chương cần đọc.
     * @param start Vị trí ký tự bắt đầu, tính từ 1.
     * @param length Số ký tự tối đa mỗi chương.
     * @return Nội dung từng chương, không theo thứ tự của [rowIds].
     */
    @Query("""
        SELECT rowid AS rowId, chapterTitle, substr(textContent, :start, :length) AS text
        FROM book_search_fts WHERE rowid IN (:rowIds)
    """)
    suspend fun getChapterTexts(rowIds: List<Long>, start: Int, length: Int): List<IndexedChapterText>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSearchIndex(indices: List<BookSearchEntity>)

    /**
     * Chuyển chỉ mục đã chuẩn bị sang truyện đích trong transaction cập nhật EPUB.
     *
     * @param stagedBookId ID tạm dùng khi đánh chỉ mục.
     * @param bookId ID nội bộ của truyện được cập nhật.
     */
    @Query("UPDATE book_search_fts SET bookId = :bookId WHERE bookId = :stagedBookId")
    suspend fun moveIndex(stagedBookId: String, bookId: String)

    @Query("DELETE FROM book_search_fts WHERE bookId = :bookId")
    suspend fun clearIndexForBook(bookId: String)
}
@Dao
interface AiRuleDao {
    @Query("""
        SELECT * FROM ai_rules
        WHERE scope = 'GLOBAL' OR (scope = 'BOOK' AND bookId = :bookId)
        ORDER BY scope ASC, source COLLATE NOCASE
    """)
    fun observeRulesForBook(bookId: String): Flow<List<AiRuleEntity>>

    @Query("""
        SELECT * FROM ai_rules
        WHERE scope = 'GLOBAL' OR (scope = 'BOOK' AND bookId = :bookId)
        ORDER BY scope ASC, source COLLATE NOCASE
    """)
    suspend fun getRulesForBook(bookId: String): List<AiRuleEntity>

    /**
     * Theo dõi quy tắc của mọi sách và quy tắc chung.
     *
     * @return Luồng danh sách quy tắc.
     */
    @Query("SELECT * FROM ai_rules")
    fun observeAllRules(): Flow<List<AiRuleEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRule(rule: AiRuleEntity)

    @Query("DELETE FROM ai_rules WHERE id = :ruleId")
    suspend fun deleteRule(ruleId: String)
}

@Dao
interface AiChapterDao {
    @Query("SELECT * FROM ai_chapter_cache WHERE bookId = :bookId AND chapterIndex = :chapterIndex")
    suspend fun getChapterCache(bookId: String, chapterIndex: Int): AiChapterCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertChapterCache(cache: AiChapterCacheEntity)

    @Query("DELETE FROM ai_chapter_cache WHERE bookId = :bookId AND chapterIndex = :chapterIndex")
    suspend fun deleteChapterCache(bookId: String, chapterIndex: Int)

    @Query("DELETE FROM ai_chapter_cache WHERE bookId = :bookId")
    suspend fun deleteBookCaches(bookId: String)
}
