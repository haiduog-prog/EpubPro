package com.epubpro.domain.repository

import com.epubpro.domain.model.ReadChapter
import com.epubpro.domain.model.ReadRange
import com.epubpro.domain.model.StoryCheck
import com.epubpro.domain.model.StoryQuestion
import kotlinx.coroutines.flow.Flow

/** Những khoảng người đọc đã đọc hoặc đã nghe, chỉ lưu trên máy. */
interface ReadRangeRepository {
    /**
     * Ghi thêm một khoảng. Sách không có trên kệ (truyện nghe online) thì không ghi gì.
     *
     * @param bookId ID sách.
     * @param chapterIndex Vị trí chương.
     * @param chapterTitle Tên chương, rỗng khi không rõ.
     * @param range Khoảng vừa đọc hoặc nghe xong.
     */
    suspend fun add(bookId: String, chapterIndex: Int, chapterTitle: String, range: ReadRange)

    /**
     * Đánh dấu nhiều chương là đã đọc trọn, khi người đọc tự xác nhận.
     *
     * @param bookId ID sách.
     * @param chapterTitles Tên chương theo vị trí.
     */
    suspend fun markWhole(bookId: String, chapterTitles: Map<Int, String>)

    /**
     * Đọc mọi khoảng của một sách.
     *
     * @param bookId ID sách.
     * @return Phần đã đọc theo vị trí chương.
     */
    suspend fun get(bookId: String): Map<Int, ReadChapter>

    /**
     * Ghi đè toàn bộ khoảng của một sách, dùng khi file sách được thay hoặc khôi phục bản sao lưu.
     *
     * @param bookId ID sách.
     * @param chapters Phần đã đọc mới.
     */
    suspend fun replace(bookId: String, chapters: List<ReadChapter>)

    /**
     * Gộp thêm phần đã đọc từ nơi khác. Chương ở cùng vị trí mà khác tên thì giữ nguyên phần trong máy.
     *
     * @param bookId ID sách.
     * @param chapters Phần đã đọc cần thêm, thuộc đúng bản sách này.
     */
    suspend fun mergeIn(bookId: String, chapters: List<ReadChapter>)
}

/** Lịch sử hỏi đáp của từng sách, chỉ lưu trên máy. */
interface StoryQuestionRepository {
    /**
     * Theo dõi các câu đã hỏi về một sách.
     *
     * @param bookId ID sách.
     * @return Câu mới hỏi trước.
     */
    fun observe(bookId: String): Flow<List<StoryQuestion>>

    /**
     * Lưu một câu hỏi; bỏ các câu quá cũ khi vượt giới hạn mỗi sách.
     *
     * @param question Câu hỏi và kết quả.
     * @return Mã dòng.
     */
    suspend fun save(question: StoryQuestion): Long

    /**
     * Xóa một câu hỏi.
     *
     * @param id Mã dòng.
     */
    suspend fun delete(id: Long)

    /**
     * Xóa mọi câu hỏi của một sách.
     *
     * @param bookId ID sách.
     */
    suspend fun clear(bookId: String)
}

/** Kết quả soát lỗi của từng sách. */
interface StoryCheckRepository {
    /**
     * Theo dõi kết quả soát của một sách.
     *
     * @param bookId ID sách.
     * @return Kết quả gần nhất, `null` khi chưa soát.
     */
    fun observe(bookId: String): Flow<StoryCheck?>

    /**
     * Đọc kết quả soát của một sách.
     *
     * @param bookId ID sách.
     * @return Kết quả gần nhất, `null` khi chưa soát.
     */
    suspend fun get(bookId: String): StoryCheck?

    /**
     * Ghi đè kết quả soát. Sách đã bị xóa thì không ghi gì.
     *
     * @param check Kết quả cần lưu.
     */
    suspend fun save(check: StoryCheck)
}
