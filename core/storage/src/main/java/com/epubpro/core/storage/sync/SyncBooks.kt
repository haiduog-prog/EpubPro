package com.epubpro.core.storage.sync

import com.epubpro.core.database.dao.LibrarySyncDao
import com.epubpro.core.database.entity.SyncBookKeyEntity
import com.epubpro.core.storage.EpubStorageManager
import com.epubpro.core.storage.WebNovelSourceStore
import com.epubpro.core.webnovel.WebNovelUrls
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.OnlineBookId
import com.epubpro.domain.repository.BookRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Sách trên kệ kèm khóa chung giữa các máy.
 *
 * @property keyByBookId Khóa theo ID sách trên máy này; thiếu sách chưa tính được khóa.
 * @param books Sách trên kệ.
 */
class SyncShelf(val keyByBookId: Map<String, String>, books: List<Book>) {
    /** Cùng khóa thì bản thêm vào trước đứng trước; không theo lần đọc, kẻo mở bản nào là đổi bản đại diện. */
    val booksByKey: Map<String, List<Book>> = books.filter { it.id in keyByBookId }
        .sortedWith(compareBy({ it.addedAt }, { it.id }))
        .groupBy { keyByBookId.getValue(it.id) }

    /**
     * Tìm khóa của một sách hoặc phiên nghe online.
     *
     * @param bookId ID trên máy này.
     * @return Khóa chung, `null` khi sách không còn trên kệ hoặc chưa tính được.
     */
    fun keyOf(bookId: String): String? =
        OnlineBookId.novelIdOrNull(bookId)?.let(SyncBooks::novelKey) ?: keyByBookId[bookId]

    /**
     * Tìm tên sách của một mục đồng bộ.
     *
     * @param itemId Mã mục: đúng khóa sách, hoặc khóa sách rồi tới `/` và phần riêng của mục.
     * @return Tên sách, `null` khi mục dùng chung cho mọi sách hoặc sách không có trên kệ.
     */
    fun titleOf(itemId: String): String? = booksByKey.entries
        .firstOrNull { (key, _) -> itemId == key || itemId.startsWith("$key/") }
        ?.value?.first()?.title

    /**
     * Tìm mọi ID trên máy này của một khóa: sách trên kệ và phiên nghe online của cùng truyện.
     *
     * @param key Khóa chung.
     * @return Các ID, sách trên kệ đứng trước; rỗng khi máy này không có.
     */
    fun bookIdsOf(key: String): List<String> =
        booksByKey[key].orEmpty().map { it.id } + listOfNotNull(SyncBooks.novelIdOf(key)?.let(OnlineBookId::of))
}

/** Nhận ra cùng một cuốn sách trên các máy, không dựa vào tên vì hai bản dịch có thể trùng tên. */
@Singleton
class SyncBooks @Inject constructor(
    private val books: BookRepository,
    private val webSources: WebNovelSourceStore,
    private val storage: EpubStorageManager,
    private val dao: LibrarySyncDao
) {
    /**
     * Đọc kệ sách, tính khóa cho sách mới.
     *
     * @return Kệ sách kèm khóa.
     */
    suspend fun shelf(): SyncShelf = withContext(Dispatchers.IO) {
        val shelfBooks = books.getAllBooks().first()
        val saved = dao.bookKeys().associate { it.bookId to it.bookKey }
        val added = mutableListOf<SyncBookKeyEntity>()
        val keys = shelfBooks.mapNotNull { book ->
            val key = book.onlineNovelId?.takeIf { it.isNotBlank() }?.let(::novelKey)
                ?: saved[book.id]
                ?: localKey(book)?.also { added += SyncBookKeyEntity(book.id, it) }
            key?.let { book.id to it }
        }.toMap()
        if (added.isNotEmpty()) dao.saveBookKeys(added)
        SyncShelf(keys, shelfBooks)
    }

    /**
     * Tính khóa cho sách không gắn với truyện trên máy chủ.
     *
     * @param book Sách trên kệ.
     * @return Khóa theo địa chỉ truyện web hoặc theo nội dung file; `null` khi không đọc được file.
     */
    private fun localKey(book: Book): String? {
        webSources.get(book.id)?.let { return "web:" + sha256(WebNovelUrls.chapterKey(it.startUrl)) }
        val file = storage.getBookFile(book.filePath)
        return try {
            if (file.isFile) "epub:" + contentFingerprint(file) else null
        } catch (_: IOException) {
            null
        }
    }

    internal companion object {
        private const val NOVEL_PREFIX = "novel:"
        private val SAFE_ID = Regex("[A-Za-z0-9._:/-]{1,180}")
        private val PAGE_EXTENSIONS = setOf("xhtml", "html", "htm")

        /**
         * Tạo khóa của truyện có trên máy chủ.
         *
         * @param novelId Mã truyện.
         * @return Khóa; mã có ký tự máy chủ không nhận trong mã mục thì được băm.
         */
        fun novelKey(novelId: String): String =
            if (SAFE_ID.matches(novelId)) NOVEL_PREFIX + novelId else "novel-hash:" + sha256(novelId)

        /**
         * Lấy lại mã truyện từ khóa.
         *
         * @param key Khóa sách.
         * @return Mã truyện, `null` khi không phải truyện trên máy chủ hoặc mã đã bị băm.
         */
        fun novelIdOf(key: String): String? =
            key.takeIf { it.startsWith(NOVEL_PREFIX) }?.removePrefix(NOVEL_PREFIX)?.takeIf { it.isNotEmpty() }

        /**
         * Tính dấu vân tay nội dung của file EPUB hoặc CBZ từ mục lục ZIP, không phải đọc cả file.
         *
         * Chỉ tính các trang chữ (không có thì tính mọi file): thông tin sách có thể mang ngày tạo khác nhau khi mỗi
         * máy tự đổi TXT hay MOBI sang EPUB.
         *
         * @param file File sách.
         * @return Mã băm dạng hex.
         * @throws IOException Khi file không phải ZIP hoặc không đọc được.
         */
        fun contentFingerprint(file: File): String = ZipFile(file).use { zip ->
            val files = zip.entries().asSequence().filterNot { it.isDirectory }.toList()
            val pages = files.filter { it.name.substringAfterLast('.').lowercase() in PAGE_EXTENSIONS }
            val lines = pages.ifEmpty { files }.sortedBy { it.name }.map { "${it.name}|${it.crc}|${it.size}" }
            sha256(lines.joinToString("\n"))
        }

        /**
         * Băm một chuỗi.
         *
         * @param text Chuỗi.
         * @return 32 ký tự hex đầu của SHA-256.
         */
        fun sha256(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
                .take(16).joinToString("") { "%02x".format(it) }
    }
}
