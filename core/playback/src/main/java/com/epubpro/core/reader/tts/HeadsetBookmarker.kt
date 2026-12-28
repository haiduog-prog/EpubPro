package com.epubpro.core.reader.tts

import android.database.SQLException
import com.epubpro.domain.model.Bookmark
import com.epubpro.domain.repository.BookmarkRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Lưu dấu trang khi bấm tai nghe. Từng lần bấm chạy lần lượt, để bấm hai cái sát nhau không cùng thấy "chưa có dấu" rồi
 * thêm hai dấu ở một chỗ.
 *
 * @param bookmarks Kho dấu trang.
 */
internal class HeadsetBookmarker(private val bookmarks: BookmarkRepository) {
    private val mutex = Mutex()

    /**
     * Thêm dấu trang nếu chỗ đó chưa có.
     *
     * @param bookmark Dấu trang cần thêm.
     * @return `true` khi chỗ đó chắc chắn đã có dấu trang, `false` khi không ghi được.
     */
    suspend fun save(bookmark: Bookmark): Boolean = mutex.withLock {
        try {
            val isMarked = bookmarks.getBookmarksForBook(bookmark.bookId).first()
                .any { it.chapterIndex == bookmark.chapterIndex && it.cfi == bookmark.cfi }
            if (!isMarked) bookmarks.addBookmark(bookmark)
            true
        } catch (_: SQLException) {
            false
        }
    }
}
