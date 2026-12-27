package com.epubpro.core.storage

import android.content.Context
import android.net.Uri
import com.epubpro.core.bookconverter.MobiEpubConverter
import com.epubpro.core.comic.ComicReadLimits
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class EpubStorageManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val booksDir = File(context.filesDir, "books").apply { if (!exists()) mkdirs() }
    private val coversDir = File(context.filesDir, "covers").apply { if (!exists()) mkdirs() }
    private val aiCacheDir = File(context.filesDir, "ai_chapters").apply { if (!exists()) mkdirs() }
    private val uploadStagingDir = File(context.filesDir, "epub_upload_staging")

    /**
     * Sao file EPUB người dùng chọn vào thư mục chờ upload riêng, giới hạn [MAX_UPLOAD_EPUB_BYTES].
     *
     * Thư mục riêng giúp [clearUploadStaging] dọn được file còn sót khi người dùng hủy upload, vì worker giữ lại
     * file khi bị hệ thống tạm dừng để lần chạy lại vẫn dùng được.
     *
     * @param uri URI nguồn từ Storage Access Framework.
     * @param originalFileName Tên file gốc, chỉ dùng để giữ phần mở rộng an toàn.
     * @return File đã sao vào thư mục chờ upload.
     * @throws BookFileTooLargeException Nếu file vượt giới hạn; file dở đã được xóa.
     * @throws IllegalStateException Nếu không mở được URI; file dở đã được xóa.
     */
    fun stageEpubForUpload(uri: Uri, originalFileName: String?): File {
        uploadStagingDir.mkdirs()
        val extension = safeExtension(originalFileName, "epub")
        val targetFile = File(uploadStagingDir, "${UUID.randomUUID()}.$extension")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(targetFile).use { output ->
                    copyWithLimit(input, output, MAX_UPLOAD_EPUB_BYTES)
                    output.fd.sync()
                }
            } ?: throw IllegalStateException("Không thể mở file EPUB từ URI")
            return targetFile
        } catch (error: Throwable) {
            targetFile.delete()
            throw error
        }
    }

    /**
     * Sao một file EPUB đã có sẵn trong thư viện nội bộ vào thư mục chờ upload riêng, giới hạn [MAX_UPLOAD_EPUB_BYTES].
     *
     * Việc tạo bản sao tách biệt đảm bảo [EpubImportWorker] có thể tự do xóa file staging sau khi hoàn tất
     * mà không ảnh hưởng tới file sách gốc người dùng đang đọc.
     *
     * @param sourceFile File sách EPUB nguồn đang lưu trong thư viện ứng dụng.
     * @param originalFileName Tên file hiển thị dùng để giữ phần mở rộng an toàn.
     * @return File đã sao vào thư mục chờ upload.
     * @throws BookFileTooLargeException Nếu file vượt giới hạn upload.
     * @throws IllegalStateException Nếu file nguồn không tồn tại hoặc không đọc được.
     */
    fun stageLocalFileForUpload(sourceFile: File, originalFileName: String?): File {
        if (!sourceFile.isFile) {
            throw IllegalStateException("File sách nguồn không tồn tại: ${sourceFile.name}")
        }
        uploadStagingDir.mkdirs()
        val extension = safeExtension(originalFileName ?: sourceFile.name, "epub")
        val targetFile = File(uploadStagingDir, "${UUID.randomUUID()}.$extension")
        try {
            sourceFile.inputStream().use { input ->
                FileOutputStream(targetFile).use { output ->
                    copyWithLimit(input, output, MAX_UPLOAD_EPUB_BYTES)
                    output.fd.sync()
                }
            }
            return targetFile
        } catch (error: Throwable) {
            targetFile.delete()
            throw error
        }
    }

    /**
     * Xóa mọi file trong thư mục chờ upload. Chỉ gọi khi chắc chắn không còn tác vụ upload nào đang chạy hoặc chờ
     * chạy lại, để dọn file còn sót của lần upload đã bị hủy.
     */
    fun clearUploadStaging() {
        uploadStagingDir.listFiles()?.forEach { runCatching { it.delete() } }
    }

    /**
     * Sao luồng dữ liệu sang file đích và dừng ngay khi vượt giới hạn, tránh làm đầy bộ nhớ trong.
     *
     * @param input Luồng nguồn.
     * @param output Luồng đích.
     * @param maxBytes Số byte tối đa cho phép.
     * @throws BookFileTooLargeException Khi tổng dữ liệu vượt [maxBytes].
     */
    internal fun copyWithLimit(input: InputStream, output: FileOutputStream, maxBytes: Long) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) throw BookFileTooLargeException(maxBytes)
            output.write(buffer, 0, read)
        }
    }

    /**
     * Sao lưu file PRC/MOBI/AZW3 vào storage nội bộ với giới hạn 100 MiB.
     *
     * File nguồn được giữ lại trong lúc Worker chuyển đổi để có thể retry sau process death.
     *
     * @param uri URI nguồn từ Storage Access Framework.
     * @param originalFileName Tên gốc dùng để giữ phần mở rộng phục vụ nhận diện định dạng.
     * @return File nguồn đã sao lưu trong thư mục books.
     * @throws IllegalStateException Nếu URI không đọc được hoặc vượt giới hạn dung lượng.
     */
    fun importLocalBookSource(uri: Uri, originalFileName: String?): File {
        val fileId = UUID.randomUUID().toString()
        val extension = safeExtension(originalFileName, "")
            .ifBlank { safeExtension(Uri.decode(uri.lastPathSegment), "") }
            .ifBlank {
                when (context.contentResolver.getType(uri)?.lowercase()?.substringBefore(';')?.trim()) {
                    "application/epub+zip",
                    "application/epub",
                    "application/x-zip-compressed-epub" -> "epub"
                    "application/x-mobipocket-ebook" -> "mobi"
                    "application/vnd.amazon.mobi8-ebook" -> "azw3"
                    "application/x-palm-database" -> "prc"
                    "application/vnd.comicbook+zip", "application/x-cbz" -> "cbz"
                    "application/zip", "application/x-zip-compressed" -> "zip"
                    "text/plain" -> "txt"
                    else -> "bin"
                }
            }
        val targetFile = File(booksDir, "$fileId.$extension")
        // Archive truyện tranh thường lớn hơn nhiều so với ebook chữ nên dùng giới hạn riêng.
        val maxBytes = if (extension == "cbz" || extension == "zip") {
            ComicReadLimits.MAX_ARCHIVE_BYTES
        } else {
            MobiEpubConverter.MAX_INPUT_BYTES
        }
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(targetFile).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        total += read
                        if (total > maxBytes) throw BookFileTooLargeException(maxBytes)
                        output.write(buffer, 0, read)
                    }
                    output.fd.sync()
                }
            } ?: throw IllegalStateException("Không thể mở file ebook từ URI: $uri")
            return targetFile
        } catch (error: Throwable) {
            targetFile.delete()
            throw error
        }
    }

    /**
     * Tạo đường dẫn EPUB mới trong storage nội bộ.
     *
     * @return File đích chưa có dữ liệu, dùng cho commit atomically sau chuyển đổi.
     */
    fun createConvertedEpubFile(): File = File(booksDir, "${UUID.randomUUID()}.epub")

    /**
     * Tạo đường dẫn CBZ mới trong storage nội bộ cho truyện tranh nhập từ thiết bị.
     *
     * @return File đích chưa có dữ liệu; tên file cũng là ID sách sau khi commit.
     */
    fun createComicFile(): File = File(booksDir, "${UUID.randomUUID()}.cbz")

    /**
     * Tạo đường dẫn cho file sách lấy lại từ bản sao lưu. Dùng lại tên file cũ (cũng là ID sách) khi còn trống, vì
     * truyện tải từ kho online nhận ra bản đã tải theo tên file.
     *
     * @param bookId ID sách trong bản sao lưu.
     * @param isComic `true` nếu là truyện tranh CBZ.
     * @return File đích chưa có dữ liệu.
     */
    fun createRestoredBookFile(bookId: String, isComic: Boolean): File {
        val extension = if (isComic) "cbz" else "epub"
        val original = bookId
            .takeIf { it.matches(Regex("[A-Za-z0-9][A-Za-z0-9_-]*\\.$extension")) }
            ?.let { File(booksDir, it) }
            ?.takeUnless { it.exists() }
        return original ?: if (isComic) createComicFile() else createConvertedEpubFile()
    }

    /**
     * Dung lượng còn trống cho file sách.
     *
     * @return Số byte ứng dụng còn ghi được.
     */
    fun availableBytes(): Long = booksDir.usableSpace

    /**
     * Lấy đường dẫn ảnh bìa nội bộ cho truyện tranh.
     *
     * @param bookFile File CBZ đã nằm trong thư viện.
     * @return File JPEG đích trong thư mục covers.
     */
    fun comicCoverFile(bookFile: File): File = File(coversDir, "${bookFile.nameWithoutExtension}_cover.jpg")

    /**
     * Save downloaded EPUB stream directly into internal app storage
     */
    fun importDownloadedEpub(inputStream: InputStream, originalFileName: String?): File {
        val fileId = UUID.randomUUID().toString()
        val extension = safeExtension(originalFileName, "epub")
        val targetFile = File(booksDir, "$fileId.$extension")

        inputStream.use { input ->
            FileOutputStream(targetFile).use { output ->
                input.copyTo(output)
            }
        }
        return targetFile
    }

    /**
     * Trả về cặp file tạm và file hoàn tất dành riêng cho một truyện online.
     *
     * @param novelId Định danh ổn định của truyện online.
     * @return Cặp đường dẫn deterministic để WorkManager có thể tiếp tục sau retry hoặc process death.
     */
    fun getOnlineDownloadFiles(novelId: String): OnlineDownloadFiles {
        val key = stableFileKey(novelId)
        return OnlineDownloadFiles(
            temporary = File(booksDir, "online_$key.epub.part"),
            completed = File(booksDir, "online_$key.epub")
        )
    }

    /**
     * Ghi nối tiếp dữ liệu EPUB vào file tạm với giới hạn dung lượng và callback tiến độ.
     *
     * @param inputStream Luồng dữ liệu HTTP cần ghi.
     * @param targetFile File tạm đích.
     * @param append True nếu tiếp tục ghi sau số byte đã có.
     * @param initialBytes Số byte đã có trước khi ghi.
     * @param totalBytes Tổng số byte dự kiến, có thể null nếu server không cung cấp.
     * @param onProgress Callback nhận số byte đã ghi và tổng byte dự kiến.
     * @return Tổng số byte hiện có trong file sau khi ghi.
     * @throws IllegalStateException Nếu file vượt quá giới hạn tải tối đa.
     */
    suspend fun appendOnlineDownload(
        inputStream: InputStream,
        targetFile: File,
        append: Boolean,
        initialBytes: Long,
        totalBytes: Long?,
        onProgress: suspend (downloadedBytes: Long, totalBytes: Long?) -> Unit
    ): Long {
        targetFile.parentFile?.mkdirs()
        var downloadedBytes = if (append) initialBytes else 0L
        inputStream.use { input ->
            FileOutputStream(targetFile, append).use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    downloadedBytes += read
                    check(downloadedBytes <= MAX_ONLINE_DOWNLOAD_BYTES) {
                        "File EPUB tải xuống vượt quá kích thước tối đa cho phép"
                    }
                    output.write(buffer, 0, read)
                    onProgress(downloadedBytes, totalBytes)
                }
                output.fd.sync()
            }
        }
        return downloadedBytes
    }

    /**
     * Đổi file tạm thành file EPUB hoàn tất bằng rename cùng thư mục đích.
     *
     * @param files Cặp file tạm và file hoàn tất của truyện.
     * @return File EPUB hoàn tất.
     * @throws IllegalStateException Nếu không thể đổi tên file atomically.
     */
    fun promoteOnlineDownload(files: OnlineDownloadFiles): File {
        check(files.temporary.isFile) { "Không tìm thấy file tải tạm" }

        if (files.completed.isFile) {
            val previousFile = File(files.completed.parentFile, files.completed.name + ".previous")
            previousFile.delete()
            check(files.completed.renameTo(previousFile)) {
                "Không thể chuẩn bị file EPUB cũ để cập nhật"
            }
            if (!files.temporary.renameTo(files.completed)) {
                previousFile.renameTo(files.completed)
                error("Không thể hoàn tất file EPUB tải xuống")
            }
            previousFile.delete()
        } else {
            check(files.temporary.renameTo(files.completed)) {
                "Không thể hoàn tất file EPUB tải xuống"
            }
        }

        downloadVersionFile(files.temporary).delete()
        check(files.completed.isFile) { "Không tìm thấy file EPUB đã hoàn tất" }
        return files.completed
    }

    /**
     * Xóa riêng file tạm trước khi bắt đầu một lần cập nhật EPUB mới.
     *
     * File EPUB đang có trong thư viện được giữ nguyên cho tới khi file mới tải xong.
     *
     * @param novelId Định danh ổn định của truyện online.
     */
    fun clearOnlineDownloadTemporary(novelId: String) {
        val temporary = getOnlineDownloadFiles(novelId).temporary
        temporary.delete()
        downloadVersionFile(temporary).delete()
    }

    /**
     * Ghi phiên bản file trên server ứng với file tải dở, để lần tải tiếp biết file đã đổi hay chưa.
     *
     * @param targetFile File tải dở.
     * @param version Phiên bản lấy từ phản hồi của server.
     * @throws java.io.IOException Khi không ghi được file.
     */
    internal fun saveDownloadVersion(targetFile: File, version: DownloadVersion) {
        downloadVersionFile(targetFile).writeText(version.encode())
    }

    /**
     * Đọc phiên bản đã ghi cùng file tải dở.
     *
     * @param targetFile File tải dở.
     * @return Phiên bản đã lưu, hoặc null nếu không có (file tải dở từ bản app cũ).
     */
    internal fun readDownloadVersion(targetFile: File): DownloadVersion? =
        downloadVersionFile(targetFile).takeIf { it.isFile }
            ?.let { file -> runCatching { DownloadVersion.decode(file.readText()) }.getOrNull() }

    /**
     * Vị trí file ghi phiên bản, đặt cạnh file tải dở.
     *
     * @param targetFile File tải dở.
     * @return File phiên bản, có thể chưa tồn tại.
     */
    private fun downloadVersionFile(targetFile: File): File = File(targetFile.path + ".version")

    /**
     * Xóa dữ liệu tải tạm và file hoàn tất của một truyện online.
     *
     * @param novelId Định danh ổn định của truyện online.
     */
    fun deleteOnlineDownloadFiles(novelId: String) {
        val files = getOnlineDownloadFiles(novelId)
        files.temporary.delete()
        downloadVersionFile(files.temporary).delete()
        files.completed.delete()
    }

    /**
     * Lưu ảnh bìa của một sách vào thư mục covers của ứng dụng.
     *
     * Ghi ra file tạm rồi đổi tên nguyên tử, nên hai tác vụ cùng lưu bìa cho một sách không thể tạo ra file
     * JPEG lẫn dữ liệu của nhau; bản ghi sau cùng thắng.
     *
     * @param bookId ID sách, dùng để đặt tên file ổn định.
     * @param inputStream Dữ liệu ảnh; luôn được đóng sau khi đọc.
     * @return Đường dẫn tuyệt đối của file bìa.
     * @throws java.io.IOException Khi không ghi được file.
     */
    fun saveCoverImage(bookId: String, inputStream: InputStream): String {
        val safeName = stableFileKey(bookId)
        val coverFile = File(coversDir, "$safeName.jpg")
        val temporaryFile = File.createTempFile("${safeName}_", ".tmp", coversDir)
        try {
            inputStream.use { input ->
                FileOutputStream(temporaryFile).use { output ->
                    input.copyTo(output)
                }
            }
            Files.move(
                temporaryFile.toPath(),
                coverFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } finally {
            temporaryFile.delete()
        }
        return coverFile.absolutePath
    }

    /**
     * Lưu ảnh bìa do người dùng chọn. Mỗi lần đổi là một file mới để nơi hiện bìa không dùng lại ảnh cũ trong bộ nhớ đệm.
     *
     * @param bookId ID sách, dùng để đặt tên file.
     * @param jpeg Dữ liệu ảnh JPEG.
     * @return Đường dẫn tuyệt đối của file bìa.
     * @throws java.io.IOException Khi không ghi được file.
     */
    fun saveCustomCover(bookId: String, jpeg: ByteArray): String =
        saveCoverImage("$bookId:${UUID.randomUUID()}", jpeg.inputStream())

    /**
     * Xóa cover nội bộ của sách nếu đường dẫn thuộc thư mục covers của ứng dụng.
     *
     * @param coverPath Đường dẫn cover có thể là file nội bộ hoặc URL từ nguồn online.
     */
    fun deleteCoverFile(coverPath: String?) {
        val path = coverPath?.takeIf { it.isNotBlank() } ?: return
        if (path.startsWith("http://", ignoreCase = true) || path.startsWith("https://", ignoreCase = true)) {
            return
        }
        try {
            val coversRoot = coversDir.canonicalFile
            val coverFile = File(path).canonicalFile
            if (coverFile.parentFile == coversRoot) {
                coverFile.delete()
            }
        } catch (_: Exception) {
            // Cleanup không được làm gián đoạn việc xóa bản ghi sách.
        }
    }

    fun getBookFile(filePath: String): File {
        return File(filePath)
    }

    fun deleteBookFile(filePath: String) {
        if (filePath.isBlank()) return
        runCatching {
            val file = File(filePath).canonicalFile
            val root = context.filesDir.canonicalFile
            if (file.path.startsWith(root.path + File.separator) && file.isFile) {
                file.delete()
            }
        }
    }

    fun saveAiChapter(bookId: String, chapterIndex: Int, html: String): String {
        val file = aiChapterFile(bookId, chapterIndex)
        writeAtomically(file, html)
        return file.absolutePath
    }

    fun readAiChapter(filePath: String?): String? {
        if (filePath.isNullOrBlank()) return null
        return runCatching {
            val file = File(filePath).canonicalFile
            val root = aiCacheDir.canonicalFile
            require(file.path.startsWith(root.path + File.separator))
            file.takeIf { it.isFile }?.readText(Charsets.UTF_8)
        }.getOrNull()
    }

    fun saveAiProgress(bookId: String, chapterIndex: Int, json: String) {
        writeAtomically(aiProgressFile(bookId, chapterIndex), json)
    }

    fun readAiProgress(bookId: String, chapterIndex: Int): String? =
        aiProgressFile(bookId, chapterIndex)
            .takeIf { it.isFile }
            ?.readText(Charsets.UTF_8)

    fun deleteAiProgress(bookId: String, chapterIndex: Int) {
        aiProgressFile(bookId, chapterIndex).delete()
    }

    fun deleteAiChapterCache(bookId: String, chapterIndex: Int) {
        aiChapterFile(bookId, chapterIndex).delete()
        aiProgressFile(bookId, chapterIndex).delete()
    }

    fun deleteAiBookCache(bookId: String) {
        aiBookDirectory(bookId).deleteRecursively()
    }

    private fun stableFileKey(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
        .take(32)

    /**
     * Chuẩn hóa phần mở rộng do provider bên ngoài cung cấp trước khi đưa vào tên file.
     *
     * @param originalFileName Tên file chưa tin cậy từ URI.
     * @param fallback Phần mở rộng dùng khi tên không hợp lệ.
     * @return Phần mở rộng chỉ gồm ký tự an toàn.
     */
    private fun safeExtension(originalFileName: String?, fallback: String): String =
        originalFileName
            ?.substringAfterLast('.', "")
            ?.lowercase()
            ?.takeIf {
                originalFileName.contains('.') && it.matches(Regex("[a-z0-9]{1,8}"))
            }
            ?: fallback

    private fun aiChapterFile(bookId: String, chapterIndex: Int): File =
        File(aiBookDirectory(bookId), "chapter_$chapterIndex.html")

    private fun aiProgressFile(bookId: String, chapterIndex: Int): File =
        File(aiBookDirectory(bookId), "chapter_$chapterIndex.progress.json")

    private fun aiBookDirectory(bookId: String): File =
        File(aiCacheDir, aiFolderName(bookId)).apply { if (!exists()) mkdirs() }

    private fun writeAtomically(target: File, content: String) {
        val parentDir = target.parentFile?.apply { mkdirs() }
        val temporary = File.createTempFile("${target.name}.", ".tmp", parentDir)
        temporary.writeText(content, Charsets.UTF_8)
        try {
            java.nio.file.Files.move(
                temporary.toPath(),
                target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: Exception) {
            try {
                java.nio.file.Files.move(
                    temporary.toPath(),
                    target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING
                )
            } catch (error: Exception) {
                temporary.delete()
                throw IllegalStateException("Không thể lưu cache AI", error)
            }
        }
    }

    companion object {
        /**
         * Tên thư mục chứa các chương AI viết lại của một sách.
         *
         * @param bookId ID sách.
         * @return Tên băm từ ID.
         */
        internal fun aiFolderName(bookId: String): String = MessageDigest.getInstance("SHA-256")
            .digest(bookId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(24)

        /** Giới hạn kích thước một file EPUB tải online để tránh làm đầy internal storage. */
        const val MAX_ONLINE_DOWNLOAD_BYTES: Long = 500L * 1024 * 1024

        /** Giới hạn kích thước file EPUB tải lên máy chủ, bằng `max_upload_bytes` mặc định của backend. */
        const val MAX_UPLOAD_EPUB_BYTES: Long = 50L * 1024 * 1024
    }
}

/**
 * Các đường dẫn bền vững cho một tác vụ tải EPUB online.
 *
 * @property temporary File đang được ghi nối tiếp.
 * @property completed File đã tải xong và có thể đưa vào thư viện.
 */
data class OnlineDownloadFiles(
    val temporary: File,
    val completed: File
)
