package com.epubpro.core.storage.network

import android.content.Context
import android.util.Log
import androidx.annotation.StringRes
import com.epubpro.core.designsystem.R
import com.epubpro.core.storage.DownloadVersion
import com.epubpro.core.storage.EpubStorageManager
import com.epubpro.core.storage.ServerPreferencesManager
import com.epubpro.core.storage.offline.OfflineChapterStore
import com.epubpro.domain.model.*
import com.epubpro.domain.repository.OnlineNovelRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Chọn thông báo dựa trên phản hồi cuối cùng sau khi cơ chế xác thực đã thử làm mới phiên.
 *
 * @param error Lỗi do yêu cầu tải danh mục trả về.
 * @param hasContent Cho biết có thể giữ lại danh sách đã tải hay không.
 * @return Tài nguyên hướng dẫn người dùng xử lý lỗi tương ứng.
 */
@StringRes
fun onlineLibraryLoadErrorRes(error: Throwable?, hasContent: Boolean): Int =
    when ((error as? retrofit2.HttpException)?.code()) {
        401 -> R.string.online_library_login_required
        403 -> R.string.online_library_access_denied
        404 -> R.string.online_library_not_found
        in 500..599 -> R.string.online_library_server_unavailable
        else -> if (hasContent) R.string.online_library_refresh_failed else R.string.online_library_load_failed
    }

/**
 * Chọn câu báo khi một yêu cầu về truyện hoặc chương online hỏng, thay cho câu lỗi thô của thư viện mạng.
 *
 * @param error Lỗi do yêu cầu trả về.
 * @param fallbackRes Câu dùng khi không rõ lý do.
 * @return Tài nguyên câu báo cho người đọc.
 */
@StringRes
fun onlineNovelErrorRes(error: Throwable?, @StringRes fallbackRes: Int): Int {
    if (error is java.net.SocketTimeoutException) return R.string.online_download_error_timeout
    if (error is IOException) return R.string.online_download_error_network
    return when ((error as? retrofit2.HttpException)?.code()) {
        401 -> R.string.online_download_error_session_expired
        403 -> R.string.online_library_access_denied
        404 -> R.string.online_novel_not_found
        408, 429, in 500..599 -> R.string.online_novel_server_unavailable
        else -> fallbackRes
    }
}

/**
 * Cho biết yêu cầu hỏng vì không tới được máy chủ hoặc máy chủ đang bận, nên lát nữa thử lại là được.
 *
 * @param error Lỗi của yêu cầu.
 * @return `true` khi nên thử lại.
 */
fun isServerUnreachable(error: Throwable): Boolean =
    error is IOException || (error as? retrofit2.HttpException)?.code().let { it == 408 || it == 429 || it != null && it in 500..599 }

/**
 * Triển khai interface [OnlineNovelRepository], xử lý giao tiếp mạng qua Retrofit, bóc tách DTO sang Domain Model
 * và lưu trữ trực tiếp file EPUB vào bộ nhớ ứng dụng.
 */
@Singleton
class OnlineNovelRepositoryImpl @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val apiService: OnlineNovelApiService,
    private val backendAuthApiService: BackendAuthApiService,
    private val storageManager: EpubStorageManager,
    private val serverPreferencesManager: ServerPreferencesManager,
    private val offlineChapters: OfflineChapterStore
) : OnlineNovelRepository {

    /**
     * Ghép đường dẫn ảnh riêng của Reader với máy chủ đang cấu hình để Coil có thể tải có xác thực.
     *
     * @param url Đường dẫn ảnh do API trả về.
     * @return URL đủ cho ảnh Reader hoặc giá trị gốc với các nguồn khác.
     */
    private fun resolveCoverUrl(url: String?): String? =
        if (url?.startsWith("/api/v1/reader/books/") == true) serverPreferencesManager.getServerOrigin() + url else url

    /**
     * Lấy danh sách tóm tắt tất cả các bộ truyện online từ server.
     */
    override suspend fun getNovels(): Result<List<OnlineNovelSummary>> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            apiService.getNovels().map { dto ->
                OnlineNovelSummary(
                    novelId = dto.novelId,
                    title = dto.title,
                    originalTitle = dto.originalTitle,
                    author = dto.author,
                    genres = dto.genre ?: emptyList(),
                    coverUrl = resolveCoverUrl(dto.coverUrl),
                    totalChapters = dto.totalChapters,
                    translatedChapters = dto.translatedChapters,
                    status = dto.status ?: "ongoing",
                    updatedAt = dto.updatedAt,
                    kind = when (dto.kind?.trim()?.lowercase()) {
                        "translated" -> OnlineNovelKind.TRANSLATED
                        "convert" -> OnlineNovelKind.CONVERT
                        "ai-convert", "ai_convert" -> OnlineNovelKind.AI_CONVERT
                        else -> null
                    }
                )
            }
        }
    }

    /**
     * Lấy chi tiết bộ truyện và danh sách chương từ server; không tới được server thì dùng bản đã giữ sẵn.
     */
    override suspend fun getNovelDetail(novelId: String): Result<OnlineNovelDetail> = withContext(Dispatchers.IO) {
        val owner = offlineChapters.currentOwner()
        val saved = offlineChapters.detail(novelId, owner) ?: return@withContext fetchNovelDetail(novelId)
        orSaved(saved) { fetchNovelDetail(novelId).onSuccess { keepDetail(it, owner) } }
    }

    /**
     * Lấy chi tiết truyện thẳng từ server.
     *
     * @param novelId Mã truyện.
     * @return Chi tiết truyện hoặc lỗi.
     */
    internal suspend fun fetchNovelDetail(novelId: String): Result<OnlineNovelDetail> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val dto = apiService.getNovelDetail(novelId)
            OnlineNovelDetail(
                novelId = dto.novelId,
                title = dto.title,
                author = dto.author,
                description = dto.description,
                coverUrl = resolveCoverUrl(dto.coverUrl),
                totalChapters = dto.totalChapters,
                translatedChapters = dto.translatedChapters,
                chapters = dto.chapters?.map { chapterDto ->
                    OnlineChapterSummary(
                        chapterIndex = chapterDto.chapterIndex,
                        chapterTitle = chapterDto.chapterTitle,
                        status = chapterDto.status ?: "raw",
                        wordCount = chapterDto.wordCount,
                        translatedTextPreview = chapterDto.translatedTextPreview
                    )
                } ?: emptyList()
            )
        }
    }

    /**
     * Lấy nội dung một chương để đọc trực tuyến; không tới được server thì dùng chương đã giữ sẵn.
     */
    override suspend fun getChapterContent(
        novelId: String,
        chapterIndex: Int,
        version: String
    ): Result<OnlineChapterContent> = withContext(Dispatchers.IO) {
        val owner = offlineChapters.currentOwner()
        val saved = if (version == TRANSLATED) offlineChapters.chapter(novelId, chapterIndex, owner) else null
        if (saved == null) return@withContext fetchChapterContent(novelId, chapterIndex, version)
        orSaved(OnlineChapterContent(novelId, chapterIndex, version, saved.content)) {
            fetchChapterContent(novelId, chapterIndex, version).onSuccess { fresh ->
                if (fresh.content.isNotBlank() && fresh.content != saved.content) {
                    keepQuietly {
                        offlineChapters.saveChapter(novelId, chapterIndex, saved.copy(content = fresh.content), owner)
                    }
                }
            }
        }
    }

    /**
     * Dùng bản đã giữ sẵn khi server không trả lời hoặc trả lời quá chậm. Các lỗi khác như hết phiên đăng nhập, mất
     * quyền xem thì vẫn báo ra.
     *
     * @param saved Bản đã giữ sẵn.
     * @param fetch Lấy bản mới từ server.
     * @return Bản mới, hoặc [saved].
     */
    private suspend fun <T> orSaved(saved: T, fetch: suspend () -> Result<T>): Result<T> {
        val result = withTimeoutOrNull(SAVED_COPY_WAIT_MS) { fetch() } ?: return Result.success(saved)
        val error = result.exceptionOrNull() ?: return result
        return if (isServerUnreachable(error)) Result.success(saved) else result
    }

    /**
     * Cập nhật thông tin truyện đang giữ sẵn.
     *
     * @param detail Thông tin vừa lấy.
     * @param owner Chủ của kho lúc bắt đầu hỏi máy chủ.
     */
    private fun keepDetail(detail: OnlineNovelDetail, owner: String) =
        keepQuietly { offlineChapters.saveDetail(detail, owner) }

    /**
     * Ghi vào kho giữ sẵn mà không làm hỏng việc đang đọc khi máy hết chỗ.
     *
     * @param write Việc ghi.
     */
    private fun keepQuietly(write: () -> Unit) {
        try {
            write()
        } catch (error: IOException) {
            Log.w(TAG, "Không ghi được chương giữ sẵn", error)
        }
    }

    /**
     * Lấy nội dung một chương thẳng từ server.
     *
     * @param novelId Mã truyện.
     * @param chapterIndex Số chương, đếm từ 1.
     * @param version Bản dịch hoặc bản gốc.
     * @return Nội dung hoặc lỗi.
     */
    internal suspend fun fetchChapterContent(
        novelId: String,
        chapterIndex: Int,
        version: String = TRANSLATED
    ): Result<OnlineChapterContent> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val dto = apiService.getChapterContent(
                novelId = novelId,
                chapterIndex = chapterIndex,
                version = version
            )
            OnlineChapterContent(
                novelId = dto.novelId,
                chapterIndex = dto.chapterIndex,
                version = dto.version,
                content = dto.content
            )
        }
    }

    /**
     * Lấy phiên bản file EPUB từ header phản hồi tải.
     *
     * @param response Phản hồi 200 (toàn bộ file) hoặc 206 (phần còn lại).
     * @return Phiên bản file trên server.
     */
    private fun downloadVersion(response: Response<ResponseBody>): DownloadVersion {
        val headers = response.headers()
        val totalBytes = if (response.code() == 206) {
            headers["Content-Range"]?.substringAfterLast('/')?.toLongOrNull()
        } else {
            response.body()?.contentLength()?.takeIf { it > 0L }
        }
        return DownloadVersion.of(headers["ETag"], headers["Last-Modified"], totalBytes)
    }

    /**
     * Tải EPUB theo luồng, hỗ trợ tiếp tục từ file .part sau khi mạng hoặc process bị gián đoạn.
     * Nếu file trên server đã đổi so với phần tải dở thì tải lại từ đầu thay vì nối hai phiên bản.
     *
     * @param novelId Mã định danh truyện trên backend.
     * @param saveFileName Tên file tương thích với contract cũ; file thực tế dùng tên deterministic theo novelId.
     * @param resumeFilePath Đường dẫn file tạm cần tiếp tục, hoặc null để dùng đường dẫn mặc định.
     * @return Flow trạng thái tải gồm byte đã ghi, tổng byte và lỗi có thể retry.
     */
    override fun downloadEpub(
        novelId: String,
        saveFileName: String,
        resumeFilePath: String?
    ): Flow<DownloadState> = flow {
        val defaultFiles = storageManager.getOnlineDownloadFiles(novelId)
        val targetFile = resumeFilePath?.let(::File) ?: defaultFiles.temporary
        var resumeOffset = targetFile.length()
        emit(DownloadState.Downloading(0, resumeOffset, null))

        try {
            var response = apiService.downloadEpub(
                novelId = novelId,
                range = resumeOffset.takeIf { it > 0 }?.let { "bytes=" + it + "-" }
            )

            val serverFileChanged = resumeOffset > 0 && response.code() == 206 &&
                storageManager.readDownloadVersion(targetFile)?.conflictsWith(downloadVersion(response)) == true
            if (resumeOffset > 0 && (response.code() == 416 || serverFileChanged)) {
                response.body()?.close()
                response.errorBody()?.close()
                FileOutputStream(targetFile).use { it.channel.truncate(0) }
                resumeOffset = 0
                response = apiService.downloadEpub(novelId = novelId, range = null)
            }

            val body = response.body()
            if (!response.isSuccessful || body == null) {
                body?.close()
                val responseCode = response.code()
                val errorBody = response.errorBody()?.use { runCatching { it.string() }.getOrNull() }
                val errorMsg = when (responseCode) {
                    502, 504 -> appContext.getString(
                        R.string.online_download_error_server_busy,
                        responseCode
                    )
                    401, 403 -> appContext.getString(R.string.online_download_error_session_expired)
                    404 -> appContext.getString(R.string.online_download_error_file_not_found)
                    409 -> appContext.getString(
                        if (isEpubBeingBuilt(errorBody)) {
                            R.string.online_download_error_building
                        } else {
                            R.string.online_download_error_outdated
                        }
                    )
                    else -> appContext.getString(
                        R.string.online_download_fail_http,
                        responseCode
                    )
                }
                val isRetryable = responseCode == 408 ||
                    responseCode == 429 ||
                    responseCode >= 500
                emit(DownloadState.Error(message = errorMsg, isRetryable = isRetryable))
                return@flow
            }
            val append = resumeOffset > 0 && response.code() == 206
            val initialBytes = if (append) resumeOffset else 0L
            if (!append && resumeOffset > 0) {
                FileOutputStream(targetFile).use { it.channel.truncate(0) }
            }
            if (!append) storageManager.saveDownloadVersion(targetFile, downloadVersion(response))
            val bodyLength = body.contentLength().takeIf { it > 0L }
            val totalBytes = response.headers()["Content-Range"]
                ?.substringAfterLast('/')
                ?.toLongOrNull()
                ?: bodyLength?.let { initialBytes + it }

            var lastProgressPercent = -1
            var lastProgressBytes = initialBytes
            val downloadedBytes = body.use { responseBody ->
                storageManager.appendOnlineDownload(
                    inputStream = responseBody.byteStream(),
                    targetFile = targetFile,
                    append = append,
                    initialBytes = initialBytes,
                    totalBytes = totalBytes
                ) { downloaded, total ->
                    val percent = if (total != null && total > 0L) {
                        (downloaded * 100L / total).toInt().coerceIn(0, 99)
                    } else {
                        // Ước lượng tiến độ theo dung lượng nhận được khi server dùng Transfer-Encoding: chunked
                        ((downloaded / (256 * 1024L)) * 5).toInt().coerceIn(1, 90)
                    }
                    val shouldEmit = percent != lastProgressPercent ||
                        downloaded - lastProgressBytes >= PROGRESS_UPDATE_BYTES
                    if (shouldEmit) {
                        lastProgressPercent = percent
                        lastProgressBytes = downloaded
                        emit(DownloadState.Downloading(percent, downloaded, total))
                    }
                }
            }
            emit(DownloadState.Downloading(100, downloadedBytes, totalBytes))
            emit(DownloadState.Success(targetFile.absolutePath))
        } catch (error: CancellationException) {
            throw error
        } catch (error: java.net.SocketTimeoutException) {
            emit(
                DownloadState.Error(
                    message = appContext.getString(R.string.online_download_error_timeout),
                    isRetryable = true
                )
            )
        } catch (error: java.net.UnknownHostException) {
            emit(
                DownloadState.Error(
                    message = appContext.getString(R.string.online_download_error_network),
                    isRetryable = true
                )
            )
        } catch (error: IOException) {
            emit(
                DownloadState.Error(
                    message = appContext.getString(R.string.online_download_error_network),
                    isRetryable = true
                )
            )
        } catch (error: Exception) {
            emit(
                DownloadState.Error(
                    message = error.message ?: appContext.getString(R.string.online_download_error),
                    isRetryable = false
                )
            )
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Yêu cầu AI dịch một chương truyện cụ thể.
     */
    override suspend fun translateChapter(
        novelId: String,
        chapterIndex: Int,
        apiKey: String,
        provider: String,
        model: String
    ): Result<OnlineChapterSummary> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val dto = apiService.translateChapter(
                novelId = novelId,
                chapterIndex = chapterIndex,
                apiKey = apiKey,
                provider = provider,
                model = model
            )
            // Gson không báo thiếu trường: thân phản hồi lạ sẽ cho chương số 0 và tên null.
            check(dto.chapterIndex == chapterIndex) { "Phản hồi dịch không khớp chương đã yêu cầu" }
            OnlineChapterSummary(
                chapterIndex = dto.chapterIndex,
                chapterTitle = dto.chapterTitle,
                status = dto.status ?: "completed",
                wordCount = dto.wordCount,
                translatedTextPreview = dto.translatedTextPreview
            )
        }
    }

    /**
     * Upload trực tiếp file từ điện thoại lên server backend với MIME type thực tế.
     */
    override suspend fun uploadEpub(
        filePath: String,
        isTranslated: Boolean,
        novelId: String?,
        autoScanCharacters: Boolean,
        contentType: String?,
        originalName: String?
    ): Result<ImportJobStatus> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val file = File(filePath)
            if (!file.exists()) {
                throw IllegalArgumentException("File không tồn tại: $filePath")
            }

            val mediaType = (contentType ?: "application/octet-stream").toMediaTypeOrNull()
            val requestFile = file.asRequestBody(mediaType)
            val uploadName = originalName
                ?.substringAfterLast('/')
                ?.substringAfterLast('\\')
                ?.replace(Regex("[\\r\\n\"]"), "_")
                ?.takeIf { it.isNotBlank() }
                ?: file.name
            val filePart = MultipartBody.Part.createFormData("file", uploadName, requestFile)
            val isTranslatedBody = isTranslated.toString().toRequestBody("text/plain".toMediaTypeOrNull())
            
            val novelIdBody = novelId?.toRequestBody("text/plain".toMediaTypeOrNull())
            val autoScanBody = autoScanCharacters.toString().toRequestBody("text/plain".toMediaTypeOrNull())

            val dto = apiService.uploadEpub(filePart, isTranslatedBody, novelIdBody, autoScanBody)
            mapToImportJobStatus(dto)
        }
    }

    /**
     * Lấy trạng thái của tiến trình upload.
     */
    override suspend fun getImportJobStatus(jobId: String): Result<ImportJobStatus> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val dto = apiService.getImportJobStatus(jobId)
            mapToImportJobStatus(dto)
        }
    }

    /**
     * Thực thi khối mạng và giữ nguyên trạng thái hủy của coroutine.
     *
     * @param block Khối suspend thực hiện request mạng.
     * @return Kết quả thành công hoặc lỗi của request.
     * @throws CancellationException Khi coroutine bị hủy.
     */
    private suspend fun <T> runCatchingCancellable(block: suspend () -> T): Result<T> {
        return try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun mapToImportJobStatus(dto: ImportJobStatusDto): ImportJobStatus {
        return ImportJobStatus(
            jobId = dto.jobId,
            novelId = dto.novelId,
            title = dto.title,
            status = dto.status,
            currentStep = dto.currentStep,
            currentChapter = dto.currentChapter,
            totalChapters = dto.totalChapters,
            progressPercentage = dto.progressPercentage,
            errorMessage = dto.errorMessage,
            createdAt = dto.createdAt,
            completedAt = dto.completedAt
        )
    }

    /**
     * Lấy luồng phát ra địa chỉ Base URL hiện tại của backend.
     */
    override fun getBaseUrl(): Flow<String> = serverPreferencesManager.baseUrlFlow

    /**
     * Cập nhật địa chỉ Base URL mới cho backend.
     */
    override suspend fun setBaseUrl(url: String) {
        withContext(Dispatchers.IO) {
            serverPreferencesManager.saveBaseUrl(url)
        }
    }

    /**
     * Kiểm tra kết nối tới server ứng viên bằng endpoint công khai `/api/auth/config` để không yêu cầu
     * gắn Bearer token sang máy chủ lạ và không bị HTTP 401 khi backend bật `auth_required`.
     * Nếu server cũ không có `/api/auth/config` (HTTP 404), thử lại bằng danh sách truyện.
     *
     * @param baseUrl Địa chỉ Base URL ứng viên cần kiểm tra.
     * @return [Result] chứa `true` nếu kết nối thành công, hoặc lỗi nếu thất bại.
     */
    override suspend fun testServerConnection(baseUrl: String): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val normalizedUrl = serverPreferencesManager.normalizeUrl(baseUrl)
            val origin = serverPreferencesManager.getServerOrigin(normalizedUrl)
            try {
                backendAuthApiService.getAuthConfigFromUrl("$origin/api/auth/config")
                true
            } catch (httpError: retrofit2.HttpException) {
                if (httpError.code() == 404) {
                    apiService.getNovelsFromBaseUrl(normalizedUrl)
                    true
                } else {
                    throw httpError
                }
            }
        }
    }

    /**
     * Phân biệt hai lý do server trả 409 khi tải EPUB: đang dựng file, hoặc file cũ chưa ai yêu cầu dựng lại.
     *
     * @param errorBody Thân lỗi dạng `{"detail": {"message", "job_id"}}`; có thể `null` hoặc không phải JSON.
     * @return `true` nếu server đang có tác vụ dựng file.
     */
    private fun isEpubBeingBuilt(errorBody: String?): Boolean = runCatching {
        !org.json.JSONObject(errorBody.orEmpty()).getJSONObject("detail").isNull("job_id")
    }.getOrDefault(false)

    private companion object {
        const val PROGRESS_UPDATE_BYTES = 64L * 1024L
        const val TRANSLATED = "translated"
        const val TAG = "OnlineNovelRepository"

        /** Đã có bản trên máy thì chỉ đợi server chừng này, kẻo sóng yếu làm đứng màn đọc cả phút. */
        const val SAVED_COPY_WAIT_MS = 4_000L
    }
}
