package com.epubpro.core.storage.sync

import com.google.gson.JsonObject

/**
 * Loại dữ liệu gồm nhiều mục nhỏ gắn với sách: dấu trang, đoạn tô màu, quy tắc.
 *
 * Mã mục suy ra từ nội dung chứ không từ ID trong máy: hai máy tự tạo cùng một mục thì vẫn là một, và khôi phục bản sao
 * lưu (mục nhận ID mới) không sinh bản trùng. Mỗi mục đi riêng nên sửa mục này không đụng tới mục khác.
 *
 * @param T Mục trên máy.
 * @param books Khóa chung của sách.
 */
abstract class BookItemsSyncKind<T : Any>(private val books: SyncBooks) : SyncKind {
    override val sendsDeletions: Boolean = true

    /**
     * Đọc mọi mục trên máy.
     *
     * @return Các mục.
     */
    protected abstract suspend fun all(): List<T>

    /**
     * Đọc các mục của một sách.
     *
     * @param bookId ID sách, `null` là các mục dùng cho mọi sách.
     * @return Các mục.
     */
    protected open suspend fun ofBook(bookId: String?): List<T> = all().filter { bookIdOf(it) == bookId }

    /**
     * Lấy sách của mục.
     *
     * @param item Mục.
     * @return ID sách, `null` khi dùng cho mọi sách.
     */
    protected abstract fun bookIdOf(item: T): String?

    /**
     * Lấy chương của mục.
     *
     * @param item Mục.
     * @return Chương bắt đầu từ 0, `null` khi mục không gắn với chương nào.
     */
    protected open fun chapterOf(item: T): Int? = null

    /**
     * Những gì làm nên mục đó trong phạm vi một sách; đổi phần này là thành mục khác.
     *
     * @param item Mục.
     * @return Chuỗi nhận dạng.
     */
    protected abstract fun identityOf(item: T): String

    /**
     * Đổi mục sang dạng gửi đi.
     *
     * @param item Mục.
     * @return Nội dung, không chứa ID của sách trên máy này.
     */
    protected abstract fun encode(item: T): JsonObject

    /**
     * Đọc mục nhận được.
     *
     * @param value Nội dung.
     * @param bookId ID sách trên máy này, `null` khi dùng cho mọi sách.
     * @param existing Mục đang có trên máy, để giữ ID.
     * @return Mục cần ghi, `null` khi nội dung không dùng được.
     */
    protected abstract fun decode(value: JsonObject, bookId: String?, existing: T?): T?

    /**
     * Ghi hoặc thay một mục trên máy.
     *
     * @param item Mục.
     */
    protected abstract suspend fun save(item: T)

    /**
     * Xóa một mục trên máy.
     *
     * @param item Mục.
     */
    protected abstract suspend fun delete(item: T)

    override suspend fun read(): LocalItems {
        // Đọc mục trước, kệ sau: sách bị xóa xen giữa thì thành "không có sách" chứ không thành "đã xóa mục".
        val items = all()
        val shelf = books.shelf()
        val values = LinkedHashMap<String, JsonObject>()
        items.forEach { item ->
            val bookId = bookIdOf(item)
            val scope = if (bookId == null) SCOPE_ALL else shelf.keyByBookId[bookId] ?: return@forEach
            values.putIfAbsent(itemId(scope, item), encode(item))
        }
        return LocalItems(values) { itemId ->
            val (scope, chapter) = parse(itemId)
            // Bản trên kệ có thể ít chương hơn máy kia: đợi có chương đó, kẻo mở nhầm chỗ.
            scope == SCOPE_ALL || shelf.booksByKey[scope].orEmpty().any { book ->
                chapter == null || book.totalChapters <= 0 || chapter < book.totalChapters
            }
        }
    }

    override suspend fun apply(itemId: String, value: JsonObject?, deviceName: String): Boolean {
        val (scope) = parse(itemId)
        val bookIds: List<String?> =
            if (scope == SCOPE_ALL) listOf(null) else books.shelf().booksByKey[scope].orEmpty().map { it.id }
        bookIds.forEach { bookId ->
            val existing = ofBook(bookId).filter { itemId(scope, it) == itemId }
            if (value == null) existing.forEach { delete(it) }
            else decode(value, bookId, existing.firstOrNull())?.let { save(it) }
        }
        return true
    }

    override suspend fun merge(
        itemId: String,
        base: JsonObject?,
        local: JsonObject?,
        remote: JsonObject?,
        deviceName: String
    ): MergeResult = mergeByField(base, local, remote)

    /**
     * Tạo mã mục.
     *
     * @param scope Khóa sách hoặc [SCOPE_ALL].
     * @param item Mục.
     * @return `khóa/chương/mã băm`.
     */
    private fun itemId(scope: String, item: T): String =
        "$scope/${chapterOf(item) ?: NO_CHAPTER}/${SyncBooks.sha256(identityOf(item))}"

    private companion object {
        const val SCOPE_ALL = "all"
        const val NO_CHAPTER = "-"

        /**
         * Tách mã mục.
         *
         * @param itemId Mã mục; phần khóa sách có thể chứa dấu `/`.
         * @return Khóa sách và chương.
         */
        fun parse(itemId: String): Pair<String, Int?> {
            val head = itemId.substringBeforeLast('/')
            return head.substringBeforeLast('/') to head.substringAfterLast('/').toIntOrNull()
        }
    }
}
