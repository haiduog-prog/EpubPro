package com.epubpro.core.storage.backup

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.epubpro.core.storage.worker.LibraryAutoBackupWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.FileNotFoundException
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lựa chọn tự sao lưu của người dùng.
 *
 * @property folder URI thư mục người dùng đã chọn.
 * @property folderName Tên thư mục để hiển thị.
 * @property includeFiles `true` nếu kèm file sách.
 * @property hasFailed `true` nếu lượt gần nhất không ghi được vào thư mục.
 * @property files URI các bản do chính ứng dụng tự tạo còn giữ trong thư mục, cũ trước mới sau.
 */
data class AutoBackupSettings(
    val folder: String,
    val folderName: String,
    val includeFiles: Boolean,
    val hasFailed: Boolean = false,
    val files: List<String> = emptyList()
)

/**
 * Tự sao lưu thư viện mỗi tuần vào một thư mục người dùng chọn.
 *
 * Ghi xong và đọc lại được bản mới rồi mới xóa bản cũ, và chỉ xóa file do chính ứng dụng tạo ra. Việc giữ vài bản
 * gần nhất tham khảo cách làm của Mihon (Apache-2.0), không dùng lại code.
 */
@Singleton
class LibraryAutoBackup internal constructor(
    private val manager: LibraryBackupManager,
    private val preferences: SharedPreferences,
    private val folders: BackupFolders,
    private val schedule: AutoBackupSchedule,
    private val clockMs: () -> Long
) {
    @Inject
    constructor(@ApplicationContext context: Context, manager: LibraryBackupManager) : this(
        manager = manager,
        preferences = context.getSharedPreferences(LibraryBackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE),
        folders = ContentBackupFolders(context),
        schedule = WorkManagerAutoBackupSchedule(context),
        clockMs = System::currentTimeMillis
    )

    private val _settings = MutableStateFlow(readSettings())

    /** Lựa chọn hiện tại; `null` khi đang tắt. */
    val settings: StateFlow<AutoBackupSettings?> = _settings.asStateFlow()

    init {
        // Lịch chạy không đi theo khi dữ liệu app được chuyển sang máy khác.
        if (_settings.value != null) schedule.start()
    }

    /**
     * Bật tự sao lưu, hoặc đổi thư mục. Sao lưu ngay một bản để chắc là thư mục ghi được; không ghi được thì giữ
     * nguyên lựa chọn cũ.
     *
     * @param folder Thư mục người dùng vừa chọn.
     * @param includeFiles `true` để kèm file sách.
     */
    fun enable(folder: Uri, includeFiles: Boolean) = manager.launchSave {
        val target = folder.toString()
        var isEnabled = false
        try {
            folders.keepAccess(folder)
            val previous = _settings.value
            val (saved, files) = saveInto(
                target, includeFiles, previous?.takeIf { it.folder == target }?.files.orEmpty(), showsProgress = true
            )
            store(AutoBackupSettings(target, folders.nameOf(folder), includeFiles, files = files))
            isEnabled = true
            if (previous != null && previous.folder != target) folders.releaseAccess(previous.folder)
            schedule.start()
            saved
        } finally {
            if (!isEnabled && _settings.value?.folder != target) folders.releaseAccess(target)
        }
    }

    /** Tắt tự sao lưu; các bản đã có trong thư mục được giữ nguyên. */
    fun disable() {
        val current = _settings.value ?: return
        schedule.stop()
        store(null)
        folders.releaseAccess(current.folder)
    }

    /**
     * Chạy một lượt tự sao lưu ở nền, không hiện gì cho người dùng ngoài trạng thái lỗi ở [settings].
     *
     * @return `false` nếu nên thử lại sau: đang bận việc khác hoặc chưa ghi được.
     */
    suspend fun run(): Boolean {
        val current = _settings.value ?: return true
        return manager.runIfIdle {
            try {
                val (_, files) = saveInto(current.folder, current.includeFiles, current.files, showsProgress = false)
                update(current.folder) { it.copy(hasFailed = false, files = files) }
                true
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                update(current.folder) { it.copy(hasFailed = true) }
                false
            }
        } ?: false
    }

    /**
     * Ghi một bản mới vào thư mục rồi bỏ các bản quá cũ.
     *
     * @param folder URI thư mục.
     * @param includeFiles `true` để kèm file sách.
     * @param existing Các bản ứng dụng đã tạo, cũ trước mới sau.
     * @param showsProgress `true` để báo tiến độ cho người dùng.
     * @return Kết quả sao lưu và các bản còn giữ.
     */
    private suspend fun saveInto(
        folder: String,
        includeFiles: Boolean,
        existing: List<String>,
        showsProgress: Boolean
    ): Pair<LibraryBackupState.Saved, List<String>> {
        val file = folders.create(folder, fileName(clockMs()))
        val saved = manager.write(file, includeFiles, showsProgress)
        val files = existing + file.toString()
        files.dropLast(MAX_FILES).forEach(folders::delete)
        return saved to files.takeLast(MAX_FILES)
    }

    /**
     * Đổi lựa chọn, trừ khi người dùng đã tắt hoặc chọn thư mục khác trong lúc đang chạy.
     *
     * @param folder Thư mục của lượt đang chạy.
     * @param change Cách đổi.
     */
    private fun update(folder: String, change: (AutoBackupSettings) -> AutoBackupSettings) {
        _settings.value?.takeIf { it.folder == folder }?.let { store(change(it)) }
    }

    /**
     * Lưu lựa chọn.
     *
     * @param settings Lựa chọn mới; `null` để tắt.
     */
    private fun store(settings: AutoBackupSettings?) {
        val json = settings?.let {
            JSONObject()
                .put("folder", it.folder)
                .put("folderName", it.folderName)
                .put("includeFiles", it.includeFiles)
                .put("hasFailed", it.hasFailed)
                .put("files", JSONArray(it.files))
                .toString()
        }
        preferences.edit().putString(KEY_AUTO_BACKUP, json).apply()
        _settings.value = settings
    }

    /**
     * Đọc lựa chọn đã lưu.
     *
     * @return Lựa chọn, hoặc `null` khi đang tắt hay dữ liệu hỏng.
     */
    private fun readSettings(): AutoBackupSettings? = runCatching {
        val json = JSONObject(preferences.getString(KEY_AUTO_BACKUP, null) ?: return null)
        val files = json.getJSONArray("files")
        AutoBackupSettings(
            folder = json.getString("folder"),
            folderName = json.getString("folderName"),
            includeFiles = json.getBoolean("includeFiles"),
            hasFailed = json.getBoolean("hasFailed"),
            files = List(files.length()) { files.getString(it) }
        )
    }.getOrNull()

    /**
     * Tên file có ngày giờ để phân biệt các bản.
     *
     * @param timeMs Thời điểm sao lưu.
     * @return Tên file ZIP.
     */
    private fun fileName(timeMs: Long): String =
        "epubpro-tu-dong-${SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.ROOT).format(Date(timeMs))}.zip"

    private companion object {
        const val KEY_AUTO_BACKUP = "auto_backup"
        const val MAX_FILES = 2
    }
}

/** Lịch chạy tự sao lưu. */
internal interface AutoBackupSchedule {
    /** Đặt lịch hằng tuần; đã có lịch thì giữ nguyên. */
    fun start()

    /** Bỏ lịch và dừng lượt đang chạy. */
    fun stop()
}

/** [AutoBackupSchedule] dùng WorkManager, chỉ chạy khi máy đang sạc và còn chỗ trống. */
private class WorkManagerAutoBackupSchedule(private val context: Context) : AutoBackupSchedule {
    override fun start() {
        val request = PeriodicWorkRequestBuilder<LibraryAutoBackupWorker>(INTERVAL_DAYS, TimeUnit.DAYS)
            .setInitialDelay(INTERVAL_DAYS, TimeUnit.DAYS)
            .setConstraints(
                Constraints.Builder().setRequiresCharging(true).setRequiresStorageNotLow(true).build()
            )
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    override fun stop() {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    private companion object {
        const val WORK_NAME = "library_auto_backup"
        const val INTERVAL_DAYS = 7L
    }
}

/** Thư mục do người dùng chọn qua bộ chọn của hệ thống. */
internal interface BackupFolders {
    /**
     * Giữ quyền ghi vào thư mục sau khi ứng dụng khởi động lại.
     *
     * @throws SecurityException Khi hệ thống không cho giữ quyền.
     */
    fun keepAccess(folder: Uri)

    /** Trả lại quyền ghi khi không dùng thư mục nữa. */
    fun releaseAccess(folder: String)

    /** Tên thư mục để hiển thị. */
    fun nameOf(folder: Uri): String

    /**
     * Tạo file ZIP rỗng trong thư mục.
     *
     * @throws IOException Khi thư mục không còn hoặc đã mất quyền.
     */
    fun create(folder: String, name: String): Uri

    /** Xóa một file; không xóa được thì bỏ qua. */
    fun delete(file: String)
}

/** [BackupFolders] dùng `ContentResolver`. */
private class ContentBackupFolders(private val context: Context) : BackupFolders {
    private val resolver get() = context.contentResolver

    override fun keepAccess(folder: Uri) = resolver.takePersistableUriPermission(folder, ACCESS_FLAGS)

    override fun releaseAccess(folder: String) {
        runCatching { resolver.releasePersistableUriPermission(Uri.parse(folder), ACCESS_FLAGS) }
    }

    override fun nameOf(folder: Uri): String = runCatching {
        resolver.query(
            documentOf(folder), arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null
        )?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: DocumentsContract.getTreeDocumentId(folder).substringAfterLast('/').substringAfterLast(':')

    override fun create(folder: String, name: String): Uri = try {
        DocumentsContract.createDocument(resolver, documentOf(Uri.parse(folder)), "application/zip", name)
            ?: throw FileNotFoundException()
    } catch (error: SecurityException) {
        throw IOException(error)
    }

    override fun delete(file: String) {
        runCatching { DocumentsContract.deleteDocument(resolver, Uri.parse(file)) }
    }

    /**
     * Đổi URI cây thư mục thành URI tài liệu của chính thư mục đó.
     *
     * @param tree URI do bộ chọn thư mục trả về.
     * @return URI tài liệu.
     */
    private fun documentOf(tree: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    private companion object {
        const val ACCESS_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
