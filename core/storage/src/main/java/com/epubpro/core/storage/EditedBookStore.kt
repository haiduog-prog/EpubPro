package com.epubpro.core.storage

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.epubpro.domain.model.Book
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Nhớ sách nào đã được người dùng tự sửa tên hay ảnh bìa, để lần cập nhật truyện sau không ghi đè bằng thông tin
 * trong file mới.
 *
 * @param prefs Nơi lưu, mỗi loại thông tin một tập mã sách.
 */
@Singleton
class EditedBookStore internal constructor(private val prefs: SharedPreferences) {

    @Inject
    constructor(@ApplicationContext context: Context) : this(
        context.getSharedPreferences("edited_books", Context.MODE_PRIVATE)
    )

    /**
     * Ghi nhận người dùng vừa sửa sách.
     *
     * @param bookId Mã sách.
     * @param names `true` nếu đã sửa tên sách hoặc tác giả.
     * @param cover `true` nếu đã đổi ảnh bìa.
     */
    @Synchronized
    fun mark(bookId: String, names: Boolean, cover: Boolean) = prefs.edit {
        if (names) putStringSet(KEY_NAMES, read(KEY_NAMES) + bookId)
        if (cover) putStringSet(KEY_COVERS, read(KEY_COVERS) + bookId)
    }

    /**
     * Cho biết người dùng đã tự sửa tên sách hoặc tác giả hay chưa.
     *
     * @param bookId Mã sách.
     * @return `true` nếu đã sửa.
     */
    fun hasEditedNames(bookId: String): Boolean = bookId in read(KEY_NAMES)

    /**
     * Cho biết người dùng đã tự đổi ảnh bìa hay chưa.
     *
     * @param bookId Mã sách.
     * @return `true` nếu đã đổi.
     */
    fun hasEditedCover(bookId: String): Boolean = bookId in read(KEY_COVERS)

    /**
     * Quên các sửa đổi của sách đã xóa, để truyện tải lại sau này dùng thông tin gốc.
     *
     * @param bookId Mã sách.
     */
    @Synchronized
    fun clear(bookId: String) = prefs.edit {
        putStringSet(KEY_NAMES, read(KEY_NAMES) - bookId)
        putStringSet(KEY_COVERS, read(KEY_COVERS) - bookId)
    }

    /**
     * Giữ lại tên sách, tác giả và ảnh bìa mà người dùng đã tự sửa.
     *
     * @param updated Thông tin sắp lưu, lấy từ bản truyện mới.
     * @param current Thông tin đang có trên kệ của chính cuốn đó, mã sách của nó được dùng để tra.
     * @return Thông tin mới với các phần đã sửa tay lấy lại từ [current].
     */
    fun keepEdits(updated: Book, current: Book): Book {
        val named = if (hasEditedNames(current.id)) {
            updated.copy(title = current.title, author = current.author)
        } else {
            updated
        }
        return if (hasEditedCover(current.id)) named.copy(coverPath = current.coverPath) else named
    }

    /** Đọc một tập mã sách; bản sao vì tập SharedPreferences trả về không được sửa. */
    private fun read(key: String): Set<String> = prefs.getStringSet(key, null).orEmpty().toSet()

    private companion object {
        const val KEY_NAMES = "names"
        const val KEY_COVERS = "covers"
    }
}
