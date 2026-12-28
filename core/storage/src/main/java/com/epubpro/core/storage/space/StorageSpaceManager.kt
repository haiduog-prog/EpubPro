package com.epubpro.core.storage.space

import android.content.Context
import androidx.core.content.edit
import com.epubpro.core.reader.engine.EpubCacheFingerprint
import com.epubpro.core.storage.ComicTranslationStore
import com.epubpro.core.storage.EpubStorageManager
import com.epubpro.core.storage.ReaderResumeSnapshot
import com.epubpro.domain.model.Book
import com.epubpro.domain.repository.BookRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import javax.inject.Inject
import javax.inject.Singleton

/** Đang có việc cần tới các file định xóa. */
class StorageInUseException : IllegalStateException("Files are in use")

/** Dọn các bộ nhớ đệm có chỉ mục riêng; xóa thẳng file của chúng sẽ làm lệch chỉ mục. */
interface ManagedCaches {
    /** Dọn ảnh lấy từ mạng. */
    suspend fun clearImages()

    /** Dọn trang web đã mở, không đụng tới đăng nhập của các trang. */
    suspend fun clearWeb()
}

/**
 * Đo dung lượng app đang dùng và dọn phần an toàn. Sách, chương AI, ghi chú, tiến độ, từ điển và cài đặt không bao
 * giờ bị xóa ở đây.
 */
@Singleton
class StorageSpaceManager internal constructor(
    context: Context,
    private val dataDir: File,
    private val books: suspend () -> List<Book>,
    private val transfers: TransferActivity,
    private val clock: () -> Long
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        bookRepository: BookRepository,
        transfers: TransferActivity
    ) : this(context, context.dataDir, { bookRepository.getAllBooks().first() }, transfers, System::currentTimeMillis)

    private val prefs = context.getSharedPreferences("storage_space", Context.MODE_PRIVATE)
    private val mutex = Mutex()

    /** Dữ liệu tạm được giữ tối đa bao nhiêu byte trên máy này, `0` là không giới hạn. */
    var cacheLimitBytes: Long
        get() = prefs.getLong(KEY_CACHE_LIMIT, DEFAULT_CACHE_LIMIT)
        set(value) = prefs.edit { putLong(KEY_CACHE_LIMIT, value) }

    /**
     * Đo dung lượng theo nhóm và theo sách.
     *
     * @return Kết quả đo tại thời điểm gọi.
     */
    suspend fun measure(): StorageReport = withContext(Dispatchers.IO) {
        val files = scan()
        val library = books()
        StorageReport(
            groups = files.groupingBy { it.group }.fold(0L) { sum, file -> sum + file.bytes }.filterValues { it > 0 },
            clearableCache = clearableUnits(files, library).groupingBy { it.kind }
                .fold(0L) { sum, unit -> sum + unit.bytes }.filterValues { it > 0 },
            books = library.map { measureBook(it, files) }.sortedByDescending { it.totalBytes },
            freeBytes = dataDir.usableSpace
        )
    }

    /**
     * Dọn mọi dữ liệu tạm tự tạo lại được, trừ file vừa dùng xong.
     *
     * @param caches Bộ dọn ảnh và trang web.
     * @return Số byte thật sự được giải phóng.
     */
    suspend fun clearCache(caches: ManagedCaches): Long = mutex.withLock {
        withContext(Dispatchers.IO) {
            val files = scan()
            val before = files.managedCacheBytes()
            val kinds = clearableUnits(files, emptyList()).map { it.kind }
            if (CacheKind.IMAGES in kinds) caches.clearImages()
            if (CacheKind.WEB in kinds) caches.clearWeb()
            val managed = (before - scan().managedCacheBytes()).coerceAtLeast(0L)
            managed + clearableUnits(scan(), books()).filterNot { it.kind in MANAGED }.sumOf { delete(it.files) }
        }
    }

    /**
     * Đưa dữ liệu tạm về dưới giới hạn, bỏ phần lâu không dùng trước. Ảnh và trang web tự có giới hạn riêng nên chỉ
     * được tính vào tổng.
     *
     * @return Số byte đã giải phóng, `0` khi còn trong giới hạn.
     */
    suspend fun trimCache(): Long = mutex.withLock {
        withContext(Dispatchers.IO) {
            val limit = cacheLimitBytes
            if (limit <= 0L) return@withContext 0L
            val files = scan()
            var excess = files.filter { it.group == StorageGroup.CACHE }.sumOf { it.bytes } - limit
            if (excess <= 0L) return@withContext 0L
            var freed = 0L
            clearableUnits(files, books()).filterNot { it.kind in MANAGED }.sortedBy { it.lastUsedAt }.forEach { unit ->
                if (excess > 0L) {
                    val bytes = delete(unit.files)
                    freed += bytes
                    excess -= bytes
                }
            }
            freed
        }
    }

    /**
     * Xóa một nhóm mà người dùng đã chọn riêng. Gói giọng VieNeu có bộ quản lý riêng nên không xóa ở đây.
     *
     * @param group Một trong [REMOVABLE].
     * @return Số byte thật sự được giải phóng.
     * @throws StorageInUseException Khi file của nhóm đang được tải, quét hoặc nhập.
     * @throws IllegalArgumentException Khi nhóm không được phép xóa.
     */
    suspend fun remove(group: StorageGroup): Long = mutex.withLock {
        require(group in REMOVABLE) { "Không được xóa nhóm $group" }
        withContext(Dispatchers.IO) {
            if (group in USED_BY_TRANSFERS && transfers.isBusy()) throw StorageInUseException()
            delete(scan().filter { it.group == group })
        }
    }

    /**
     * Một file của app.
     *
     * @property file File trên máy.
     * @property path Đường dẫn tương đối với thư mục dữ liệu.
     * @property bytes Kích thước.
     */
    private class StoredFile(val file: File, val path: String, val bytes: Long) {
        val group = StorageLayout.groupOf(path)
    }

    /**
     * Những file tạm phải xóa cùng nhau.
     *
     * @property kind Loại dữ liệu tạm.
     * @property files Các file.
     * @property lastUsedAt Lần dùng gần nhất biết được.
     */
    private class CacheUnit(val kind: CacheKind, val files: List<StoredFile>, val lastUsedAt: Long) {
        val bytes = files.sumOf { it.bytes }
    }

    /**
     * Liệt kê mọi file trong thư mục dữ liệu, bỏ qua liên kết để không ra ngoài và không tính trùng.
     *
     * @return Các file cùng kích thước.
     */
    private fun scan(): List<StoredFile> {
        val root = dataDir.path.length + 1
        return dataDir.walkTopDown()
            .onEnter { it == dataDir || !Files.isSymbolicLink(it.toPath()) }
            .filter { it.isFile && !Files.isSymbolicLink(it.toPath()) }
            .map { StoredFile(it, it.path.substring(root).replace(File.separatorChar, '/'), it.length()) }
            .toList()
    }

    /**
     * Gom file tạm thành đơn vị dọn, bỏ những phần vừa dùng.
     *
     * @param files Các file của app.
     * @param library Các sách trong thư viện, cho biết lần đọc gần nhất.
     * @return Các đơn vị dọn được.
     */
    private fun clearableUnits(files: List<StoredFile>, library: List<Book>): List<CacheUnit> {
        val lastRead = HashMap<String, Long>()
        library.forEach { book -> cacheFoldersOf(book).forEach { lastRead[it] = book.lastReadAt } }
        val now = clock()
        val webBytes = files.filter { it.group == StorageGroup.CACHE && StorageLayout.cacheKindOf(it.path) == CacheKind.WEB }
            .sumOf { it.bytes }
        // File rỗng là khóa của cơ sở dữ liệu, xóa không được thêm chỗ.
        return files.filter { it.group == StorageGroup.CACHE && it.bytes > 0L }
            .groupBy { StorageLayout.cleaningUnitOf(it.path) }
            .map { (unit, members) ->
                val modified = members.maxOf { it.file.lastModified() }
                CacheUnit(StorageLayout.cacheKindOf(members.first().path), members, maxOf(modified, lastRead[unit] ?: 0L))
            }
            .filter { it.kind != CacheKind.WEB || webBytes >= MIN_WEB_BYTES }
            .filter { it.kind in MANAGED || now - it.lastUsedAt >= if (it.kind == CacheKind.TEMPORARY) DAY_MS else IN_USE_MS }
    }

    /**
     * Đo dung lượng của một sách.
     *
     * @param book Sách.
     * @param files Các file của app.
     * @return Dung lượng của sách.
     */
    private fun measureBook(book: Book, files: List<StoredFile>): BookStorage {
        val aiFolder = "${StorageLayout.AI_CHAPTERS}/${EpubStorageManager.aiFolderName(book.id)}/"
        val cacheFolders = cacheFoldersOf(book)
        return BookStorage(
            bookId = book.id,
            title = book.title,
            bookBytes = listOfNotNull(book.filePath, book.coverPath).filter { it.isNotBlank() }.sumOf { File(it).length() },
            aiBytes = files.filter { it.path.startsWith(aiFolder) }.sumOf { it.bytes },
            cacheBytes = files.filter { StorageLayout.cleaningUnitOf(it.path) in cacheFolders }.sumOf { it.bytes }
        )
    }

    /**
     * Các đơn vị dữ liệu tạm thuộc về một sách.
     *
     * @param book Sách.
     * @return Đường dẫn tương đối, cùng dạng với [StorageLayout.cleaningUnitOf].
     */
    private fun cacheFoldersOf(book: Book): Set<String> {
        val canonicalPath = runCatching { File(book.filePath).canonicalPath }.getOrDefault(book.filePath)
        return setOf(
            "${StorageLayout.COMIC_TRANSLATIONS}/${ComicTranslationStore.folderName(book.id)}",
            "${StorageLayout.READER_SNAPSHOTS}/${ReaderResumeSnapshot.computeContentHash(book.id)}",
            "${StorageLayout.EPUB_STRUCTURE}/${EpubCacheFingerprint.computeSha256(canonicalPath)}.json"
        )
    }

    /**
     * Xóa file và thư mục rỗng còn lại.
     *
     * @param files Các file cần xóa.
     * @return Số byte của những file đã xóa được.
     */
    private fun delete(files: List<StoredFile>): Long {
        val freed = files.sumOf { if (it.file.delete()) it.bytes else 0L }
        // Chỉ xóa được khi đã rỗng; thư mục gốc của mỗi loại được giữ vì các kho chỉ tạo nó một lần.
        files.mapNotNull { it.file.parentFile }.distinct()
            .filter { it.path.substring(dataDir.path.length + 1).count { char -> char == File.separatorChar } >= 2 }
            .forEach { it.delete() }
        return freed
    }

    /**
     * Tổng dung lượng ảnh và trang web.
     *
     * @return Số byte.
     */
    private fun List<StoredFile>.managedCacheBytes(): Long =
        filter { it.group == StorageGroup.CACHE && StorageLayout.cacheKindOf(it.path) in MANAGED }.sumOf { it.bytes }

    companion object {
        /** Các nhóm được xóa bằng [remove]. */
        val REMOVABLE = setOf(
            StorageGroup.OFFLINE_CHAPTERS,
            StorageGroup.VOICE_BASIC,
            StorageGroup.OCR_MODEL,
            StorageGroup.UPDATE,
            StorageGroup.TRANSFERS
        )
        const val DEFAULT_CACHE_LIMIT = 1L shl 30

        private val USED_BY_TRANSFERS = setOf(StorageGroup.OCR_MODEL, StorageGroup.TRANSFERS)
        private val MANAGED = setOf(CacheKind.IMAGES, CacheKind.WEB)
        private const val KEY_CACHE_LIMIT = "cache_limit_bytes"

        /** Dưới mức này thì không dọn: chỉ riêng việc mở WebView để dọn đã tạo ra vài MB. */
        private const val MIN_WEB_BYTES = 5_000_000L
        private const val IN_USE_MS = 10 * 60_000L
        private const val DAY_MS = 24 * 60 * 60_000L
    }
}
