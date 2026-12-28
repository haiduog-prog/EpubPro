package com.epubpro.core.storage.backup

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Việc đang làm với bản sao lưu. */
enum class LibraryBackupTask { SAVE, READ, RESTORE }

/** Lý do không sao lưu hoặc khôi phục được. */
enum class LibraryBackupError {
    /** File được chọn không phải bản sao lưu của ứng dụng hoặc đã hỏng. */
    NOT_A_BACKUP,

    /** Bản sao lưu do phiên bản ứng dụng mới hơn tạo ra. */
    NEWER_VERSION,

    /** Máy không đủ chỗ trống. */
    NOT_ENOUGH_SPACE,

    /** Không ghi được file sao lưu. */
    CANNOT_WRITE,

    /** Không đọc được file sao lưu, hoặc việc khôi phục bị ngắt giữa chừng. */
    CANNOT_READ
}

/**
 * Một cuốn trên kệ có thể là sách trong bản sao lưu.
 *
 * @property id Mã sách trên kệ.
 * @property chapterCount Số chương, `0` khi không rõ.
 * @property addedAt Lúc thêm vào kệ (mili-giây).
 * @property firstChapters Tên vài chương đầu.
 */
data class ShelfCandidate(val id: String, val chapterCount: Int, val addedAt: Long, val firstChapters: List<String>)

/**
 * Sách trong bản sao lưu trùng tên với sách trên kệ nhưng có thể là bản khác.
 *
 * @property id Mã sách trong bản sao lưu.
 * @property title Tên sách.
 * @property chapterCount Số chương, `0` khi không rõ.
 * @property firstChapters Tên vài chương đầu; rỗng với bản sao lưu cũ.
 * @property hasFile `true` khi có thể lấy lại thành sách riêng.
 * @property candidates Các cuốn trùng tên trên kệ.
 */
data class UnsureBackupBook(
    val id: String,
    val title: String,
    val chapterCount: Int,
    val firstChapters: List<String>,
    val hasFile: Boolean,
    val candidates: List<ShelfCandidate>
)

/**
 * Tóm tắt bản sao lưu để người dùng xem trước khi khôi phục.
 *
 * @property createdAt Thời điểm sao lưu (mili-giây).
 * @property bookCount Số sách trong bản sao lưu.
 * @property bookmarkCount Số dấu trang.
 * @property highlightCount Số đoạn tô màu.
 * @property onShelfCount Số sách đã có sẵn trên kệ và ghép được ngay.
 * @property restorableCount Số sách sẽ được lấy lại từ file.
 * @property missingFileCount Số sách không có trên kệ và bản sao lưu cũng không kèm file.
 * @property hasSettings `true` nếu có cài đặt đọc, quy tắc lọc, giọng hoặc cách phát âm riêng của sách.
 * @property unsureBooks Các sách trùng tên cần người dùng chọn; không tính trong ba số đếm sách ở trên.
 */
data class LibraryBackupSummary(
    val createdAt: Long,
    val bookCount: Int,
    val bookmarkCount: Int,
    val highlightCount: Int,
    val onShelfCount: Int,
    val restorableCount: Int,
    val missingFileCount: Int,
    val hasSettings: Boolean,
    val unsureBooks: List<UnsureBackupBook> = emptyList()
)

/** Trạng thái sao lưu và khôi phục thư viện. */
sealed interface LibraryBackupState {
    /** Không có việc nào đang chạy hoặc chờ người dùng xem. */
    data object Idle : LibraryBackupState

    /**
     * Đang làm.
     *
     * @property task Việc đang làm.
     * @property done Số sách đã xong.
     * @property total Tổng số sách; 0 khi chưa biết.
     */
    data class Working(val task: LibraryBackupTask, val done: Int = 0, val total: Int = 0) : LibraryBackupState

    /** Đã đọc bản sao lưu, chờ người dùng đồng ý khôi phục. */
    data class ReadyToRestore(val summary: LibraryBackupSummary) : LibraryBackupState

    /**
     * Đã sao lưu xong.
     *
     * @property bookCount Số sách trong bản sao lưu.
     * @property fileCount Số sách có kèm file.
     */
    data class Saved(val bookCount: Int, val fileCount: Int) : LibraryBackupState

    /** Đã khôi phục xong. */
    data class Restored(val result: LibraryRestoreResult) : LibraryBackupState

    /** Không làm được. */
    data class Failed(val task: LibraryBackupTask, val error: LibraryBackupError) : LibraryBackupState
}

/**
 * Sao lưu cả thư viện ra một file do người dùng chọn nơi lưu, và khôi phục từ file đó.
 *
 * Việc chạy trong phạm vi của ứng dụng nên không bị ngắt khi người dùng sang màn khác. File sao lưu không chứa phiên
 * đăng nhập, khóa AI hay cookie.
 */
@Singleton
class LibraryBackupManager internal constructor(
    private val archive: LibraryBackupArchive,
    private val preferences: SharedPreferences,
    private val documents: BackupDocuments,
    private val scope: CoroutineScope,
    private val clockMs: () -> Long
) {
    @Inject
    constructor(@ApplicationContext context: Context, archive: LibraryBackupArchive) : this(
        archive = archive,
        preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE),
        documents = ContentBackupDocuments(context),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        clockMs = System::currentTimeMillis
    )

    private val _state = MutableStateFlow<LibraryBackupState>(LibraryBackupState.Idle)

    /** Trạng thái hiện tại, giữ nguyên khi màn hình đóng và mở lại. */
    val state: StateFlow<LibraryBackupState> = _state.asStateFlow()

    private val _lastBackupAt = MutableStateFlow(preferences.getLong(KEY_LAST_BACKUP_AT, 0L))

    /** Thời điểm sao lưu gần nhất (mili-giây); 0 nếu chưa sao lưu lần nào. */
    val lastBackupAt: StateFlow<Long> = _lastBackupAt.asStateFlow()

    private var job: Job? = null

    /** Chỉ một việc được đọc hoặc ghi thư viện tại một thời điểm, kể cả lượt tự sao lưu chạy nền. */
    private val workLock = Mutex()
    @Volatile
    private var pending: Pair<Uri, LibraryBackup>? = null

    /**
     * Tính dung lượng các file sách sẽ được kèm trong bản sao lưu.
     *
     * @return Tổng số byte.
     */
    suspend fun bookFilesSize(): Long = withContext(Dispatchers.IO) { archive.bookFilesSize() }

    /**
     * Sao lưu thư viện vào tài liệu người dùng vừa tạo. Bị dừng hoặc lỗi thì xóa tài liệu dở dang.
     *
     * @param uri Tài liệu đích.
     * @param includeFiles `true` để kèm file sách.
     */
    fun save(uri: Uri, includeFiles: Boolean) = launchSave { write(uri, includeFiles, showsProgress = true) }

    /**
     * Chạy một lượt sao lưu có hiện tiến độ và kết quả cho người dùng. Bỏ qua khi đang có việc khác chạy.
     *
     * @param block Phần ghi, dùng [write].
     */
    internal fun launchSave(block: suspend () -> LibraryBackupState.Saved) = start(LibraryBackupTask.SAVE, block)

    /**
     * Ghi bản sao lưu rồi đọc lại để chắc là dùng được. Bị dừng hoặc lỗi thì xóa tài liệu dở dang.
     *
     * @param uri Tài liệu đích.
     * @param includeFiles `true` để kèm file sách.
     * @param showsProgress `true` để báo tiến độ ra [state].
     * @return Kết quả sao lưu.
     * @throws IOException Khi không ghi hoặc không đọc lại được.
     */
    internal suspend fun write(uri: Uri, includeFiles: Boolean, showsProgress: Boolean): LibraryBackupState.Saved {
        var isSaved = false
        try {
            val createdAt = clockMs()
            val backup = archive.write(documents.openOutput(uri), includeFiles, createdAt) { done, total ->
                if (showsProgress) _state.value = LibraryBackupState.Working(LibraryBackupTask.SAVE, done, total)
            }
            archive.verify(documents.openInput(uri), backup)
            isSaved = true
            preferences.edit().putLong(KEY_LAST_BACKUP_AT, createdAt).apply()
            _lastBackupAt.value = createdAt
            return LibraryBackupState.Saved(backup.books.size, backup.books.count { it.fileEntry != null })
        } finally {
            if (!isSaved) documents.delete(uri)
        }
    }

    /**
     * Chạy một việc ở nền, chỉ khi không có việc sao lưu hay khôi phục nào khác đang chạy.
     *
     * @param block Việc cần chạy.
     * @return Kết quả của [block], hoặc `null` nếu đang bận.
     */
    internal suspend fun <T : Any> runIfIdle(block: suspend () -> T): T? {
        if (!workLock.tryLock()) return null
        return try {
            withContext(Dispatchers.IO) { block() }
        } finally {
            workLock.unlock()
        }
    }

    /**
     * Đọc bản sao lưu để người dùng xem trước; chưa thay đổi gì trong thư viện.
     *
     * @param uri File người dùng chọn.
     */
    fun open(uri: Uri) = start(LibraryBackupTask.READ) {
        val backup = archive.readManifest(documents.openInput(uri))
        val match = archive.findOnShelf(backup)
        val onShelf = match.same + match.named
        val missing = backup.books.filter { it.book.id !in onShelf && it.book.id !in match.unsure }
        pending = uri to backup
        LibraryBackupState.ReadyToRestore(
            LibraryBackupSummary(
                createdAt = backup.createdAt,
                bookCount = backup.books.size,
                bookmarkCount = backup.books.sumOf { it.bookmarks.size },
                highlightCount = backup.books.sumOf { it.highlights.size },
                onShelfCount = onShelf.size,
                restorableCount = missing.count { it.fileEntry != null },
                missingFileCount = missing.count { it.fileEntry == null },
                hasSettings = backup.readerSettings != null || backup.contentFilter.rules.isNotEmpty() ||
                    backup.books.any { it.voice != null || it.pronunciations.isNotEmpty() } ||
                    backup.onlineListening.any { it.voice != null || it.pronunciations.isNotEmpty() },
                unsureBooks = backup.books.mapNotNull { item ->
                    match.unsure[item.book.id]?.let { candidates ->
                        UnsureBackupBook(
                            id = item.book.id,
                            title = item.book.title,
                            chapterCount = item.book.totalChapters,
                            firstChapters = item.firstChapters,
                            hasFile = item.fileEntry != null,
                            candidates = candidates.map {
                                ShelfCandidate(it.id, it.totalChapters, it.addedAt, archive.firstChapters(it.id))
                            }
                        )
                    }
                }
            )
        )
    }

    /**
     * Khôi phục bản sao lưu vừa đọc bằng [open].
     *
     * @param includeSettings `true` để dùng lại cài đặt đọc và quy tắc lọc.
     * @param choices Sách trên kệ đã chọn cho từng [UnsureBackupBook], theo mã sách trong bản sao lưu.
     */
    fun restore(includeSettings: Boolean, choices: Map<String, String> = emptyMap()) {
        val (uri, backup) = pending ?: return
        start(LibraryBackupTask.RESTORE) {
            val result = archive.restore({ documents.openInput(uri) }, backup, includeSettings, choices) { done, total ->
                _state.value = LibraryBackupState.Working(LibraryBackupTask.RESTORE, done, total)
            }
            LibraryBackupState.Restored(result)
        }
    }

    /** Dừng việc đang chạy. Các sách đã khôi phục xong vẫn được giữ. */
    fun cancel() {
        job?.cancel()
    }

    /** Đóng kết quả, lỗi hoặc bản xem trước; không ảnh hưởng việc đang chạy. */
    fun dismiss() {
        if (_state.value is LibraryBackupState.Working) return
        pending = null
        _state.value = LibraryBackupState.Idle
    }

    /**
     * Chạy một việc, đổi lỗi thành [LibraryBackupState.Failed]. Bỏ qua khi đang có việc khác chạy.
     *
     * @param task Loại việc.
     * @param block Phần thực hiện; trả về trạng thái khi xong.
     */
    @Synchronized
    private fun start(task: LibraryBackupTask, block: suspend () -> LibraryBackupState) {
        if (job?.isActive == true) return
        _state.value = LibraryBackupState.Working(task)
        job = scope.launch {
            _state.value = try {
                workLock.withLock { block() }
            } catch (error: CancellationException) {
                _state.value = LibraryBackupState.Idle
                throw error
            } catch (error: Exception) {
                LibraryBackupState.Failed(task, errorOf(task, error))
            }
        }
    }

    /** Chọn lý do hiển thị cho một lỗi. */
    private fun errorOf(task: LibraryBackupTask, error: Exception): LibraryBackupError = when {
        error is NotEnoughSpaceException -> LibraryBackupError.NOT_ENOUGH_SPACE
        task == LibraryBackupTask.SAVE -> LibraryBackupError.CANNOT_WRITE
        error is NewerLibraryBackupException -> LibraryBackupError.NEWER_VERSION
        error is NotALibraryBackupException -> LibraryBackupError.NOT_A_BACKUP
        else -> LibraryBackupError.CANNOT_READ
    }

    internal companion object {
        const val PREFERENCES_NAME = "library_backup_prefs"
        private const val KEY_LAST_BACKUP_AT = "last_backup_at"
    }
}

/** Đọc và ghi tài liệu do người dùng chọn qua bộ chọn của hệ thống. */
internal interface BackupDocuments {
    /**
     * Mở tài liệu để ghi từ đầu.
     *
     * @throws IOException Khi không mở được.
     */
    fun openOutput(uri: Uri): OutputStream

    /**
     * Mở tài liệu để đọc từ đầu.
     *
     * @throws IOException Khi không mở được.
     */
    fun openInput(uri: Uri): InputStream

    /** Xóa tài liệu dở dang; nơi lưu không cho xóa thì bỏ qua. */
    fun delete(uri: Uri)
}

/** [BackupDocuments] dùng `ContentResolver`. */
private class ContentBackupDocuments(private val context: Context) : BackupDocuments {
    override fun openOutput(uri: Uri): OutputStream = access {
        // Một số nơi lưu không hỗ trợ "wt"; tài liệu vừa tạo vốn rỗng nên "w" cũng đủ.
        runCatching { context.contentResolver.openOutputStream(uri, "wt") }.getOrNull()
            ?: context.contentResolver.openOutputStream(uri)
    }

    override fun openInput(uri: Uri): InputStream = access { context.contentResolver.openInputStream(uri) }

    override fun delete(uri: Uri) {
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
    }

    /** Đổi việc mất quyền hoặc không có dữ liệu thành [IOException]. */
    private fun <T : Any> access(open: () -> T?): T = try {
        open() ?: throw FileNotFoundException()
    } catch (error: SecurityException) {
        throw IOException(error)
    }
}
