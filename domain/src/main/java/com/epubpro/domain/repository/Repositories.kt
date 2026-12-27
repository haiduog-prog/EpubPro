package com.epubpro.domain.repository

import com.epubpro.domain.model.*
import kotlinx.coroutines.flow.Flow

interface BookRepository {
    fun getAllBooks(): Flow<List<Book>>
    suspend fun getBookById(id: String): Book?
    suspend fun insertBook(book: Book)
    suspend fun deleteBook(id: String)
    suspend fun updateLastRead(id: String, timestamp: Long)

    /**
     * Cập nhật đường dẫn cover nếu sách vẫn giữ đúng file nguồn và chưa có cover.
     *
     * @param id Định danh sách.
     * @param filePath Đường dẫn file EPUB tại thời điểm quét.
     * @param coverPath Đường dẫn cover đã trích xuất.
     * @return true nếu bản ghi vẫn hợp lệ và đã được cập nhật.
     */
    suspend fun updateCoverPathIfMissing(id: String, filePath: String, coverPath: String): Boolean

    /**
     * Đổi thông tin hiển thị của sách, không đụng tới file và tiến độ đọc.
     *
     * @param id Định danh sách.
     * @param title Tên sách mới.
     * @param author Tác giả mới, rỗng nếu không rõ.
     * @param coverPath Đường dẫn bìa mới, `null` nếu không có bìa.
     */
    suspend fun updateDetails(id: String, title: String, author: String, coverPath: String?)

    /**
     * Liên kết một sách cục bộ trong thư viện với `novel_id` trên máy chủ VPS sau khi tải lên thành công,
     * để các lần đọc/TTS tiếp theo tự động đồng bộ tiến độ với web và thiết bị khác.
     *
     * @param id Định danh sách cục bộ trong Room.
     * @param onlineNovelId Mã định danh bộ truyện trả về từ backend.
     * @return `true` nếu đã cập nhật bản ghi sách tương ứng.
     */
    suspend fun updateOnlineNovelId(id: String, onlineNovelId: String): Boolean

    fun getReadingProgress(bookId: String): Flow<ReadingProgress?>
    fun getAllReadingProgress(): Flow<List<ReadingProgress>>
    suspend fun saveReadingProgress(progress: ReadingProgress)

    /**
     * Lấy cuốn sách có thời điểm đọc gần nhất ([Book.lastReadAt] > 0).
     *
     * @return Đối tượng [Book] đọc gần nhất hoặc null nếu chưa có cuốn sách nào được đọc.
     */
    suspend fun getLatestReadBook(): Book?

    /**
     * Lấy trực tiếp tiến độ đọc của một cuốn sách.
     *
     * @param bookId Định danh cuốn sách.
     * @return Bản ghi [ReadingProgress] hoặc null nếu chưa lưu tiến độ.
     */
    suspend fun getReadingProgressDirect(bookId: String): ReadingProgress?
}

interface BookmarkRepository {
    fun getBookmarksForBook(bookId: String): Flow<List<Bookmark>>

    /**
     * Theo dõi dấu trang của tất cả sách, mới nhất trước.
     *
     * @return Luồng danh sách dấu trang; rỗng khi chưa lưu dấu trang nào.
     */
    fun getAllBookmarks(): Flow<List<Bookmark>>
    suspend fun addBookmark(bookmark: Bookmark)
    suspend fun deleteBookmark(id: String)

    fun getHighlightsForBook(bookId: String): Flow<List<Highlight>>

    /**
     * Theo dõi highlight của tất cả sách, mới nhất trước.
     *
     * @return Luồng danh sách highlight; rỗng khi chưa có highlight nào.
     */
    fun getAllHighlights(): Flow<List<Highlight>>
    suspend fun addHighlight(highlight: Highlight)
    suspend fun deleteHighlight(id: String)
}

interface SearchRepository {
    /**
     * Tìm cụm từ trong toàn bộ nội dung một cuốn sách, quét lần lượt từ chương đầu.
     *
     * @param bookId ID sách.
     * @param query Chữ người đọc gõ; xem quy tắc khớp ở [BookTextQuery].
     * @return Luồng kết quả tăng dần, phần tử cuối có [BookSearchProgress.isFinished] bằng `true`.
     */
    fun searchInBook(bookId: String, query: String): Flow<BookSearchProgress>

    /**
     * Đọc chữ đã lập chỉ mục của một khoảng chương, theo lô nên hủy sớm thì các lô sau không bị đọc.
     *
     * @param bookId ID sách.
     * @param chapters Khoảng chỉ số chương cần đọc (tăng dần).
     * @return Luồng phát lần lượt theo thứ tự chương, mỗi chương một lần; chương không có trong chỉ mục thì bỏ qua.
     */
    fun readIndexedChapters(bookId: String, chapters: IntRange): Flow<IndexedChapter>

    /**
     * Liệt kê các chương đã có dữ liệu tìm kiếm.
     *
     * @param bookId ID sách.
     * @return Chỉ số các chương; rỗng nếu sách chưa được đánh chỉ mục.
     */
    suspend fun getIndexedChapterIndices(bookId: String): Set<Int>
    suspend fun clearIndexForBook(bookId: String)
    suspend fun indexBookContent(bookId: String, chapters: List<Pair<Int, Pair<String, String>>>) // index: (title, textContent)
}

/** Lập nốt dữ liệu tìm kiếm cho sách còn thiếu, chẳng hạn khi app bị tắt giữa lúc nhập sách. */
interface BookSearchIndexer {
    /**
     * Chờ hoặc tự lập cho tới khi sách có đủ dữ liệu tìm kiếm. Việc lập vẫn chạy tiếp khi luồng bị hủy.
     *
     * @param bookId ID sách.
     * @return Luồng tiến độ, kết thúc khi xong hoặc không lập được; kết thúc ngay, không phát gì nếu sách đã đủ.
     */
    fun fillGaps(bookId: String): Flow<SearchIndexProgress>
}

interface AiRuleRepository {
    fun observeRulesForBook(bookId: String): Flow<List<AiRule>>
    suspend fun getRulesForBook(bookId: String): List<AiRule>

    /**
     * Theo dõi quy tắc chung và quy tắc riêng của mọi sách.
     *
     * @return Luồng danh sách quy tắc.
     */
    fun observeAllRules(): Flow<List<AiRule>>
    suspend fun upsertRule(rule: AiRule)
    suspend fun deleteRule(ruleId: String)
}

interface AiChapterRepository {
    suspend fun getChapterCache(bookId: String, chapterIndex: Int): AiChapterCache?
    suspend fun upsertChapterCache(cache: AiChapterCache)
    suspend fun deleteChapterCache(bookId: String, chapterIndex: Int)
    suspend fun deleteBookCaches(bookId: String)
}
