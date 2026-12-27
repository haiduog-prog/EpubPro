package com.epubpro.core.ocr

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Mô tả một file model ONNX của VietOCR được tải theo yêu cầu khi người dùng quét sách giấy.
 *
 * @property fileName Tên file lưu trong thư mục model trên máy.
 * @property url Địa chỉ tải trực tiếp, ghim cố định theo commit để nội dung không thay đổi.
 * @property expectedBytes Kích thước chính xác theo byte.
 * @property sha256 Mã băm SHA-256 chữ thường dùng kiểm tra toàn vẹn trước khi lưu chính thức.
 */
data class VietOcrArtifact(
    val fileName: String,
    val url: String,
    val expectedBytes: Long,
    val sha256: String
)

/**
 * Tải theo yêu cầu và kiểm tra toàn vẹn bộ model VietOCR ONNX (~39 MiB), tách khỏi APK cài đặt.
 *
 * Model được lưu tại `noBackupFilesDir/vietocr/<phiên bản>` để dùng lại ngoại tuyến ở các lần quét sau
 * và tương thích nguyên vẹn với bản đã giải nén trước đây. Hỗ trợ nối tiếp qua HTTP `Range` khi mạng gián đoạn.
 *
 * @param rootDirProvider Cung cấp thư mục gốc `vietocr` trên bộ nhớ trong.
 * @param vocabTextProvider Đọc bảng ký tự `vietocr_vocab.txt` nhỏ (229 byte) đóng gói sẵn trong assets.
 * @param artifacts Danh sách file model ONNX bắt buộc.
 * @param streamOpener Mở luồng tải theo URL và vị trí byte bắt đầu (cho phép giả lập trong unit test).
 */
@Singleton
class VietOcrModelDownloader internal constructor(
    private val rootDirProvider: () -> File,
    private val vocabTextProvider: () -> String,
    private val artifacts: List<VietOcrArtifact> = REQUIRED_ARTIFACTS,
    private val streamOpener: (url: String, rangeStart: Long) -> RemoteModelStream = ::openHttpStream
) {
    private val downloadMutex = Mutex()

    @Inject
    constructor(@ApplicationContext context: Context) : this(
        rootDirProvider = { File(context.noBackupFilesDir, ROOT_DIR) },
        vocabTextProvider = {
            context.assets.open("$ROOT_DIR/$VOCAB_FILE").bufferedReader(Charsets.UTF_8).use { it.readText() }
        }
    )

    /**
     * Trả về thư mục model nếu đủ toàn bộ file ONNX hợp lệ và bảng ký tự đã sẵn sàng trên máy.
     *
     * @return Thư mục model sẵn sàng nạp, hoặc `null` nếu chưa tải đủ.
     */
    fun readyDirOrNull(): File? {
        val target = versionDir()
        if (!artifacts.all { isModelFilePresent(File(target, it.fileName), it.expectedBytes) }) {
            return null
        }
        val vocabFile = File(target, VOCAB_FILE)
        if (!vocabFile.isFile || vocabFile.length() <= 0L) {
            runCatching { ensureVocabFile(target) }.getOrElse { return null }
        }
        return target
    }

    /**
     * Đảm bảo toàn bộ model VietOCR và bảng ký tự đã có trên máy; nếu thiếu thì tải về và kiểm tra SHA-256.
     *
     * @param onProgress Callback báo phần trăm hoàn thành (`0..100`) trong quá trình tải.
     * @return Thư mục chứa đầy đủ file model hợp lệ.
     * @throws IOException Nếu không tải được hoặc file tải về sai kích thước / sai SHA-256.
     */
    suspend fun ensureModelsReady(
        onProgress: suspend (percent: Int) -> Unit = {}
    ): File = downloadMutex.withLock {
        withContext(Dispatchers.IO) {
            readyDirOrNull()?.let { return@withContext it }

            val root = rootDirProvider()
            val target = versionDir()
            root.listFiles()?.filter { it.name != MODEL_VERSION }?.forEach { it.deleteRecursively() }
            if (!target.isDirectory && !target.mkdirs()) {
                throw IOException("Không tạo được thư mục lưu model VietOCR")
            }

            ensureVocabFile(target)

            val totalBytes = artifacts.sumOf { it.expectedBytes }.coerceAtLeast(1L)
            var lastReportedPercent = -1

            suspend fun reportProgress(downloadedBytes: Long) {
                val percent = ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
                if (percent != lastReportedPercent) {
                    lastReportedPercent = percent
                    onProgress(percent)
                }
            }

            for (artifact in artifacts) {
                currentCoroutineContext().ensureActive()
                val destination = File(target, artifact.fileName)
                if (isModelFilePresent(destination, artifact.expectedBytes)) continue

                val completedBefore = artifacts
                    .filter { isModelFilePresent(File(target, it.fileName), it.expectedBytes) }
                    .sumOf { it.expectedBytes }
                downloadArtifactWithRetry(artifact, destination) { currentFileBytes ->
                    reportProgress(completedBefore + currentFileBytes)
                }
            }

            reportProgress(totalBytes)
            target
        }
    }

    /**
     * Tải một file model kèm thử lại khi mạng chập chờn và kiểm tra toàn vẹn SHA-256.
     *
     * @param artifact Đặc tả file cần tải.
     * @param destination File đích cuối cùng.
     * @param onFileBytes Callback báo tổng byte đã có của file này.
     * @throws IOException Nếu mọi lượt tải đều thất bại hoặc sai mã băm.
     */
    private suspend fun downloadArtifactWithRetry(
        artifact: VietOcrArtifact,
        destination: File,
        onFileBytes: suspend (Long) -> Unit
    ) {
        val partial = File(destination.parentFile, "${artifact.fileName}.part")
        var lastError: IOException? = null

        for (attempt in 1..MAX_ATTEMPTS_PER_FILE) {
            currentCoroutineContext().ensureActive()
            try {
                downloadSingleAttempt(artifact, partial, onFileBytes)
                verifyIntegrity(partial, artifact)
                if (destination.exists() && !destination.delete()) {
                    throw IOException("Không thể thay thế file model cũ: ${artifact.fileName}")
                }
                if (!partial.renameTo(destination)) {
                    throw IOException("Không thể lưu file model: ${artifact.fileName}")
                }
                return
            } catch (error: CancellationException) {
                throw error
            } catch (error: IOException) {
                lastError = error
                if (attempt < MAX_ATTEMPTS_PER_FILE) {
                    delay(RETRY_DELAY_MS * attempt)
                }
            }
        }
        throw lastError ?: IOException("Không thể tải ${artifact.fileName}")
    }

    /**
     * Thực hiện một lượt tải có hỗ trợ nối tiếp `Range` từ file `.part`.
     *
     * @param artifact Đặc tả file cần tải.
     * @param partial File tạm đang tải dở.
     * @param onFileBytes Callback báo số byte hiện có của file.
     * @throws IOException Khi máy chủ trả mã lỗi hoặc ngắt luồng sớm.
     */
    private suspend fun downloadSingleAttempt(
        artifact: VietOcrArtifact,
        partial: File,
        onFileBytes: suspend (Long) -> Unit
    ) {
        var existingBytes = if (partial.isFile) partial.length() else 0L
        if (existingBytes > artifact.expectedBytes) {
            partial.delete()
            existingBytes = 0L
        }
        if (existingBytes == artifact.expectedBytes) {
            onFileBytes(existingBytes)
            return
        }

        val remote = try {
            streamOpener(artifact.url, existingBytes)
        } catch (error: RangeNotSatisfiableException) {
            partial.delete()
            existingBytes = 0L
            streamOpener(artifact.url, 0L)
        }
        try {
            val append = remote.isPartialContent && existingBytes > 0L
            if (!append && existingBytes > 0L) {
                partial.delete()
                existingBytes = 0L
            }
            var totalForFile = existingBytes
            var sinceEmit = 0L
            onFileBytes(totalForFile)

            remote.inputStream.use { input ->
                FileOutputStream(partial, append).use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        totalForFile += read
                        sinceEmit += read
                        if (sinceEmit >= PROGRESS_STEP_BYTES) {
                            sinceEmit = 0L
                            onFileBytes(totalForFile)
                        }
                    }
                    output.flush()
                }
            }
            onFileBytes(totalForFile)
        } finally {
            remote.close()
        }
    }

    /**
     * Xác minh kích thước và SHA-256 của file tạm. File còn thiếu được giữ để lượt sau tải nối tiếp; file thừa hoặc
     * sai mã băm bị xóa để tải sạch từ đầu.
     *
     * @param file File tạm vừa tải xong.
     * @param artifact Đặc tả kích thước và mã băm mong đợi.
     * @throws IOException Nếu kích thước hoặc SHA-256 không khớp.
     */
    private fun verifyIntegrity(file: File, artifact: VietOcrArtifact) {
        val actualSize = file.length()
        if (actualSize != artifact.expectedBytes) {
            if (actualSize > artifact.expectedBytes) file.delete()
            throw IOException(
                "Kích thước ${artifact.fileName} không khớp ($actualSize != ${artifact.expectedBytes})"
            )
        }
        val actualHash = sha256Hex(file)
        if (!actualHash.equals(artifact.sha256, ignoreCase = true)) {
            file.delete()
            throw IOException("Mã kiểm tra SHA-256 của ${artifact.fileName} không khớp")
        }
    }

    /**
     * Ghi bảng ký tự `vietocr_vocab.txt` ra thư mục model nếu chưa có.
     *
     * @param target Thư mục phiên bản model hiện tại.
     * @throws IOException Nếu ghi file thất bại.
     */
    private fun ensureVocabFile(target: File) {
        val vocabFile = File(target, VOCAB_FILE)
        if (vocabFile.isFile && vocabFile.length() > 0L) return
        if (!target.isDirectory && !target.mkdirs()) {
            throw IOException("Không tạo được thư mục bảng ký tự VietOCR")
        }
        val partial = File(target, "$VOCAB_FILE.part")
        partial.writeText(vocabTextProvider(), Charsets.UTF_8)
        if (!partial.renameTo(vocabFile)) {
            partial.delete()
            throw IOException("Không lưu được bảng ký tự VietOCR")
        }
    }

    private fun versionDir(): File = File(rootDirProvider(), MODEL_VERSION)

    private fun isModelFilePresent(file: File, expectedBytes: Long): Boolean =
        file.isFile && file.length() == expectedBytes

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        internal const val ROOT_DIR = "vietocr"
        /** Đổi khi nâng cấp file model ONNX để thiết bị tự dọn thư mục cũ. */
        internal const val MODEL_VERSION = "2"
        internal const val ENCODER_FILE = "vietocr_encoder.onnx"
        internal const val DECODER_FILE = "vietocr_decoder.onnx"
        internal const val VOCAB_FILE = "vietocr_vocab.txt"

        private const val MODEL_BASE_URL =
            "https://raw.githubusercontent.com/haiduog-prog/EpubPro/f2d44e68ff234052fb23b8919dd5ecf6904f331d/core/ocr/src/main/assets/vietocr"

        private const val BUFFER_SIZE = 64 * 1024
        private const val PROGRESS_STEP_BYTES = 256L * 1024L
        private const val CONNECT_TIMEOUT_MS = 20_000
        private const val READ_TIMEOUT_MS = 60_000
        private const val MAX_REDIRECTS = 8
        private const val MAX_ATTEMPTS_PER_FILE = 3
        private const val RETRY_DELAY_MS = 1_000L
        private const val HTTP_RANGE_NOT_SATISFIABLE = 416
        private const val USER_AGENT = "EpubProAndroid/1.0"
        private val CONTENT_RANGE_REGEX = Regex("""^bytes\s+(\d+)-(\d+|\*)/(\d+|\*)$""", RegexOption.IGNORE_CASE)
        private val REDIRECT_STATUSES = setOf(
            HttpURLConnection.HTTP_MOVED_PERM,
            HttpURLConnection.HTTP_MOVED_TEMP,
            HttpURLConnection.HTTP_SEE_OTHER,
            307,
            308
        )

        /** Danh sách model VietOCR ONNX ghim cố định kích thước và SHA-256. */
        val REQUIRED_ARTIFACTS = listOf(
            VietOcrArtifact(
                fileName = ENCODER_FILE,
                url = "$MODEL_BASE_URL/$ENCODER_FILE",
                expectedBytes = 30_291_830L,
                sha256 = "62ae453a235b1a5842434bd5f2db47d10d9c76546b444afb447609367620d011"
            ),
            VietOcrArtifact(
                fileName = DECODER_FILE,
                url = "$MODEL_BASE_URL/$DECODER_FILE",
                expectedBytes = 10_433_101L,
                sha256 = "a7c6dc0b3533045007c1569becf717904e2354e8de3ce6a95c761462cb443ff7"
            )
        )

        /**
         * Mở kết nối HTTP GET theo chuyển hướng và hỗ trợ `Range` khi tiếp tục tải.
         *
         * @param initialUrl URL đích.
         * @param rangeStart Vị trí byte muốn tiếp tục (`> 0` để gửi header `Range`).
         * @return Luồng đọc từ máy chủ.
         * @throws IOException Khi máy chủ phản hồi lỗi hoặc vượt quá số lần chuyển hướng.
         */
        private fun openHttpStream(initialUrl: String, rangeStart: Long): RemoteModelStream {
            var currentUrl = initialUrl
            repeat(MAX_REDIRECTS) {
                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", USER_AGENT)
                    if (rangeStart > 0L) {
                        setRequestProperty("Range", "bytes=$rangeStart-")
                    }
                }
                val status = conn.responseCode
                if (status in REDIRECT_STATUSES) {
                    val location = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (location.isNullOrBlank()) {
                        throw IOException("Thiếu header Location khi chuyển hướng HTTP $status")
                    }
                    val resolved = URL(URL(currentUrl), location)
                    if (!resolved.protocol.equals("https", ignoreCase = true)) {
                        throw IOException("Từ chối chuyển hướng không phải HTTPS: ${resolved.protocol}")
                    }
                    currentUrl = resolved.toString()
                } else if (status == HTTP_RANGE_NOT_SATISFIABLE && rangeStart > 0L) {
                    conn.disconnect()
                    throw RangeNotSatisfiableException()
                } else if (status == HttpURLConnection.HTTP_OK || status == HttpURLConnection.HTTP_PARTIAL) {
                    val isMatchingPartial = if (status == HttpURLConnection.HTTP_PARTIAL) {
                        val contentRangeStart = parseContentRangeStart(conn.getHeaderField("Content-Range"))
                        contentRangeStart == null || contentRangeStart == rangeStart
                    } else {
                        false
                    }
                    if (status == HttpURLConnection.HTTP_PARTIAL && !isMatchingPartial) {
                        conn.disconnect()
                        throw RangeNotSatisfiableException()
                    }
                    return RemoteModelStream(
                        inputStream = conn.inputStream,
                        isPartialContent = isMatchingPartial,
                        onClose = { conn.disconnect() }
                    )
                } else {
                    conn.disconnect()
                    throw IOException("Máy chủ từ chối tải model VietOCR (HTTP $status)")
                }
            }
            throw IOException("Vượt quá số lần chuyển hướng tối đa ($MAX_REDIRECTS)")
        }

        /**
         * Trích xuất vị trí byte bắt đầu từ header `Content-Range` (ví dụ `bytes 1024-2047/4096`).
         *
         * @param header Giá trị header `Content-Range`.
         * @return Vị trí byte bắt đầu, hoặc `null` nếu không có hoặc sai định dạng.
         */
        private fun parseContentRangeStart(header: String?): Long? {
            if (header.isNullOrBlank()) return null
            return CONTENT_RANGE_REGEX.find(header.trim())?.groupValues?.get(1)?.toLongOrNull()
        }
    }
}

/** Ngoại lệ nội bộ khi máy chủ trả HTTP 416 hoặc `Content-Range` không khớp offset yêu cầu. */
private class RangeNotSatisfiableException : IOException("Range không khớp")

/**
 * Luồng tải một file model từ xa kèm cờ cho biết máy chủ có phản hồi `206 Partial Content` hay không.
 *
 * @property inputStream Luồng byte đọc dữ liệu.
 * @property isPartialContent `true` nếu luồng nối tiếp từ offset đã yêu cầu.
 * @property onClose Giải phóng kết nối mạng tương ứng.
 */
internal class RemoteModelStream(
    val inputStream: InputStream,
    val isPartialContent: Boolean,
    private val onClose: () -> Unit = {}
) {
    /** Đóng kết nối phía sau luồng tải. */
    fun close() = onClose()
}
