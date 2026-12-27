package com.epubpro.core.storage.update

import android.content.Context
import com.epubpro.core.storage.ServerPreferencesManager
import com.epubpro.core.storage.network.FallbackDns
import com.google.gson.Gson
import com.google.gson.JsonParseException
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Hỏi máy chủ bản EpubPro mới nhất và tải APK về bộ nhớ đệm riêng của app.
 *
 * Dùng HTTP client riêng: không gắn token đăng nhập hay API key, không đi theo chuyển hướng, nên file chỉ có thể tới
 * từ đúng máy chủ đang cấu hình.
 *
 * @param originProvider Cho địa chỉ gốc máy chủ, ví dụ `https://example.com`.
 * @param updatesDir Thư mục chứa APK, phải trùng thư mục khai báo cho `FileProvider`.
 * @param callFactory HTTP client.
 * @param inspector Đọc thông tin gói cài đặt.
 */
@Singleton
class AppUpdateRepository internal constructor(
    private val originProvider: () -> String,
    private val updatesDir: File,
    private val callFactory: Call.Factory,
    private val inspector: ApkInspector
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        serverPreferences: ServerPreferencesManager,
        fallbackDns: FallbackDns,
        inspector: ApkInspector
    ) : this(
        originProvider = serverPreferences::getServerOrigin,
        updatesDir = File(context.cacheDir, UPDATES_DIR),
        callFactory = OkHttpClient.Builder()
            .dns(fallbackDns)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build(),
        inspector = inspector
    )

    private val gson = Gson()

    /** Lượt tải bị hủy có thể còn kẹt ở socket; lượt sau phải đợi nó thoát hẳn mới ghi file. */
    private val downloadMutex = Mutex()

    /**
     * Hỏi máy chủ có bản mới hơn bản đang cài không.
     *
     * @return Bản mới, hoặc `null` nếu đang dùng bản mới nhất hay máy chủ chưa phát hành bản nào.
     * @throws AppUpdateException Khi không hỏi được hoặc dữ liệu trả về không dùng được.
     */
    suspend fun checkLatest(): AppUpdate? = withContext(Dispatchers.IO) {
        val installed = inspector.installed()
        val origin = originProvider().toHttpUrlOrNull()?.takeIf { it.isHttps }
            ?: throw AppUpdateException(AppUpdateError.SERVER, "Chỉ nhận bản cập nhật qua HTTPS")
        val url = origin.newBuilder()
            .encodedPath(LATEST_PATH)
            .addQueryParameter("package", installed.packageName)
            .addQueryParameter("current_version_code", installed.versionCode.toString())
            .build()
        val body = fetch(url) { response ->
            if (response.code == 404) return@fetch null
            response.requireSuccess().string()
        } ?: return@withContext null
        val dto = try {
            gson.fromJson(body, AppUpdateDto::class.java)
        } catch (error: JsonParseException) {
            throw AppUpdateException(AppUpdateError.SERVER, "Phản hồi không phải JSON hợp lệ", error)
        }
        parse(dto, origin, installed)
    }

    /**
     * Tải APK, kiểm tra kích thước, mã băm, gói và chữ ký. File đúng đã tải từ trước thì dùng lại.
     *
     * @param update Bản cần tải.
     * @param onProgress Nhận phần trăm đã tải (0..100) mỗi khi thay đổi.
     * @return File APK sẵn sàng để cài.
     * @throws AppUpdateException Khi tải không xong hoặc file không hợp lệ; file hỏng đã được xóa.
     */
    suspend fun download(update: AppUpdate, onProgress: (Int) -> Unit = {}): File = downloadMutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                downloadLocked(update, onProgress)
            } catch (error: AppUpdateException) {
                throw error
            } catch (error: IOException) {
                throw AppUpdateException(AppUpdateError.NO_SPACE, "Không lưu được file", error)
            }
        }
    }

    /**
     * Phần thân của [download], chạy khi đã giữ [downloadMutex].
     *
     * @param update Bản cần tải.
     * @param onProgress Nhận phần trăm đã tải.
     * @return File APK sẵn sàng để cài.
     * @throws IOException Khi không ghi được file.
     */
    private suspend fun downloadLocked(update: AppUpdate, onProgress: (Int) -> Unit): File {
        val target = File(updatesDir, "epubpro-${update.versionCode}.apk")
        val partial = File(updatesDir, "${target.name}.part")
        updatesDir.mkdirs()
        updatesDir.listFiles()?.filter { it != target }?.forEach(File::delete)
        if (target.isFile) {
            if (target.length() == update.sizeBytes && sha256Of(target) == update.sha256 && isUpgrade(target, update)) {
                onProgress(100)
                return target
            }
            target.delete()
        }
        // Lần cài cần thêm chỗ cho hệ thống giải nén, nhưng phần đó Android tự kiểm tra và tự báo.
        if (updatesDir.usableSpace < update.sizeBytes) {
            throw AppUpdateException(AppUpdateError.NO_SPACE, "Cần ${update.sizeBytes} byte")
        }
        try {
            val url = update.apkUrl.toHttpUrlOrNull()
                ?: throw AppUpdateException(AppUpdateError.SERVER, "Địa chỉ tải không hợp lệ")
            val hash = fetch(url) { it.requireSuccess().writeTo(partial, update.sizeBytes, onProgress) }
            if (partial.length() != update.sizeBytes || hash != update.sha256) {
                throw AppUpdateException(AppUpdateError.CORRUPTED, "Sai kích thước hoặc SHA-256")
            }
            if (!isUpgrade(partial, update)) {
                throw AppUpdateException(AppUpdateError.UNTRUSTED, "APK không phải bản nâng cấp của app này")
            }
            if (!partial.renameTo(target)) throw IOException("Không đổi được tên file tải về")
            return target
        } finally {
            partial.delete()
        }
    }

    /** Xóa mọi APK đã tải, gọi khi app đã ở bản mới nhất. */
    suspend fun clearDownloads() = withContext(Dispatchers.IO) {
        updatesDir.listFiles()?.forEach(File::delete)
        Unit
    }

    /**
     * Kiểm tra dữ liệu máy chủ trả về và đổi sang [AppUpdate].
     *
     * @param dto Dữ liệu thô.
     * @param origin Gốc máy chủ, dùng để ghép và đối chiếu địa chỉ tải.
     * @param installed App đang cài.
     * @return Bản mới, hoặc `null` nếu không mới hơn bản đang cài.
     * @throws AppUpdateException Khi thiếu trường bắt buộc, sai gói, hoặc địa chỉ tải trỏ sang máy chủ khác.
     */
    private fun parse(dto: AppUpdateDto?, origin: HttpUrl, installed: ApkIdentity): AppUpdate? {
        if (dto == null || dto.versionCode <= 0 || dto.packageName != installed.packageName) {
            throw AppUpdateException(AppUpdateError.SERVER, "Thông tin phiên bản không hợp lệ")
        }
        if (dto.versionCode <= installed.versionCode) return null
        val apkUrl = dto.apkUrl?.let(origin::resolve)
            ?.takeIf { it.isHttps && it.host == origin.host && it.port == origin.port }
        val sha256 = dto.sha256?.lowercase()?.takeIf(SHA256_PATTERN::matches)
        if (apkUrl == null || sha256 == null || dto.size !in 1..MAX_APK_BYTES) {
            throw AppUpdateException(AppUpdateError.SERVER, "Thông tin file APK không hợp lệ")
        }
        return AppUpdate(
            versionCode = dto.versionCode,
            versionName = dto.versionName?.takeIf(String::isNotBlank) ?: dto.versionCode.toString(),
            sizeBytes = dto.size,
            sha256 = sha256,
            changelog = dto.changelog?.trim().orEmpty(),
            apkUrl = apkUrl.toString(),
            isRequired = dto.forceUpdate || dto.minSupportedCode > installed.versionCode
        )
    }

    /**
     * Xác nhận file là bản nâng cấp cài đè được: cùng gói, cùng chữ ký, đúng phiên bản đã báo, chạy được trên máy này.
     *
     * @param file File APK.
     * @param update Bản đã báo cho người dùng.
     * @return `true` nếu cài đè được.
     */
    private fun isUpgrade(file: File, update: AppUpdate): Boolean {
        val installed = inspector.installed()
        val apk = inspector.inspect(file) ?: return false
        return apk.packageName == installed.packageName &&
            apk.versionCode == update.versionCode &&
            apk.versionCode > installed.versionCode &&
            apk.signers.isNotEmpty() && apk.signers == installed.signers &&
            apk.runsOnThisDevice
    }

    /**
     * Gọi GET và đổi mọi lỗi kết nối thành [AppUpdateException].
     *
     * @param url Địa chỉ cần gọi.
     * @param read Đọc phản hồi; phản hồi tự đóng sau đó.
     * @return Kết quả của [read].
     * @throws AppUpdateException Khi không kết nối được hoặc [read] báo lỗi.
     */
    private inline fun <T> fetch(url: HttpUrl, read: (okhttp3.Response) -> T): T = try {
        callFactory.newCall(Request.Builder().url(url).build()).execute().use(read)
    } catch (error: AppUpdateException) {
        throw error
    } catch (error: IOException) {
        throw AppUpdateException(AppUpdateError.NETWORK, "Không kết nối được máy chủ", error)
    }

    /**
     * Lấy nội dung của phản hồi thành công.
     *
     * @return Nội dung phản hồi.
     * @throws AppUpdateException Khi mã HTTP không phải 200.
     */
    private fun okhttp3.Response.requireSuccess(): ResponseBody =
        body?.takeIf { code == 200 } ?: throw AppUpdateException(AppUpdateError.SERVER, "HTTP $code")

    /**
     * Ghi nội dung ra file, vừa ghi vừa tính mã băm. Dừng ngay khi vượt kích thước đã báo.
     *
     * @param file File đích, ghi đè từ đầu.
     * @param expectedBytes Kích thước máy chủ đã báo.
     * @param onProgress Nhận phần trăm mỗi khi thay đổi.
     * @return SHA-256 dạng hex chữ thường.
     * @throws AppUpdateException Khi máy chủ gửi nhiều hơn đã báo hoặc không ghi được file.
     * @throws IOException Khi mạng rớt.
     */
    private suspend fun ResponseBody.writeTo(file: File, expectedBytes: Long, onProgress: (Int) -> Unit): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE)
        var written = 0L
        var lastPercent = -1
        val input = byteStream()
        file.outputStream().use { output ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                written += read
                if (written > expectedBytes) {
                    throw AppUpdateException(AppUpdateError.CORRUPTED, "File lớn hơn kích thước đã báo")
                }
                try {
                    output.write(buffer, 0, read)
                } catch (error: IOException) {
                    throw AppUpdateException(AppUpdateError.NO_SPACE, "Không ghi được file", error)
                }
                digest.update(buffer, 0, read)
                val percent = (written * 100 / expectedBytes).toInt()
                if (percent != lastPercent) {
                    lastPercent = percent
                    onProgress(percent)
                }
            }
        }
        return digest.digest().toHex()
    }

    /**
     * Tính SHA-256 của một file.
     *
     * @param file File cần tính.
     * @return Mã băm dạng hex chữ thường.
     */
    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHex()
    }

    companion object {
        /** Thư mục con của `cacheDir`; đổi thì phải đổi cả `res/xml/update_paths.xml` của module app. */
        const val UPDATES_DIR = "updates"

        private const val LATEST_PATH = "/api/app-updates/android/latest"
        private const val MAX_APK_BYTES = 300L * 1024 * 1024
        private const val BUFFER_SIZE = 64 * 1024
        private val SHA256_PATTERN = Regex("[0-9a-f]{64}")
    }
}
