package com.epubpro.core.storage.update

import androidx.annotation.StringRes
import com.epubpro.core.designsystem.R
import com.google.gson.annotations.SerializedName
import java.io.File
import java.io.IOException

/**
 * Bản phát hành mới nhất do `GET /api/app-updates/android/latest` trả về. Mọi trường đều có thể thiếu vì Gson
 * không kiểm tra, nên phải qua [AppUpdateRepository] trước khi dùng.
 *
 * @property packageName Tên gói của APK.
 * @property versionCode Mã phiên bản.
 * @property versionName Tên phiên bản hiển thị.
 * @property minSupportedCode Mã phiên bản thấp nhất server còn hỗ trợ.
 * @property sha256 Mã băm SHA-256 của file APK.
 * @property size Kích thước file theo byte.
 * @property changelog Những thay đổi của bản này.
 * @property apkUrl Đường dẫn tải, tính từ gốc máy chủ.
 * @property forceUpdate Server yêu cầu cập nhật.
 */
internal data class AppUpdateDto(
    @SerializedName("package") val packageName: String? = null,
    @SerializedName("version_code") val versionCode: Long = 0,
    @SerializedName("version_name") val versionName: String? = null,
    @SerializedName("min_supported_code") val minSupportedCode: Long = 0,
    @SerializedName("sha256") val sha256: String? = null,
    @SerializedName("size") val size: Long = 0,
    @SerializedName("changelog") val changelog: String? = null,
    @SerializedName("apk_url") val apkUrl: String? = null,
    @SerializedName("force_update") val forceUpdate: Boolean = false
)

/**
 * Bản cập nhật đã kiểm tra dữ liệu, mới hơn bản đang cài.
 *
 * @property versionCode Mã phiên bản.
 * @property versionName Tên phiên bản hiển thị.
 * @property sizeBytes Kích thước file APK.
 * @property sha256 Mã băm SHA-256 (chữ thường) mà file tải về phải khớp.
 * @property changelog Những thay đổi, chuỗi rỗng nếu không có.
 * @property apkUrl Địa chỉ HTTPS đầy đủ, cùng máy chủ với API.
 * @property isRequired `true` nếu máy chủ không còn hỗ trợ bản đang cài.
 */
data class AppUpdate(
    val versionCode: Long,
    val versionName: String,
    val sizeBytes: Long,
    val sha256: String,
    val changelog: String,
    val apkUrl: String,
    val isRequired: Boolean
)

/** Lý do kiểm tra hoặc tải bản cập nhật không thành công. */
enum class AppUpdateError {
    /** Không kết nối được, hoặc mạng rớt giữa chừng. */
    NETWORK,

    /** Máy chủ báo lỗi hoặc trả dữ liệu không dùng được. */
    SERVER,

    /** Bộ nhớ máy không đủ chỗ cho file. */
    NO_SPACE,

    /** File tải về sai kích thước hoặc sai mã băm. */
    CORRUPTED,

    /** File không phải bản nâng cấp hợp lệ của app này: khác gói, chữ ký, phiên bản hoặc loại máy. */
    UNTRUSTED
}

/** Câu báo lỗi cho người dùng. */
@get:StringRes
val AppUpdateError.messageRes: Int
    get() = when (this) {
        AppUpdateError.NETWORK -> R.string.app_update_error_network
        AppUpdateError.SERVER -> R.string.app_update_error_server
        AppUpdateError.NO_SPACE -> R.string.app_update_error_no_space
        AppUpdateError.CORRUPTED -> R.string.app_update_error_corrupted
        AppUpdateError.UNTRUSTED -> R.string.app_update_error_untrusted
    }

/**
 * Lỗi khi kiểm tra hoặc tải bản cập nhật.
 *
 * @property reason Lý do để giao diện chọn câu báo.
 * @param message Chi tiết kỹ thuật, không hiện cho người dùng.
 * @param cause Lỗi gốc nếu có.
 */
class AppUpdateException(
    val reason: AppUpdateError,
    message: String,
    cause: Throwable? = null
) : IOException(message, cause)

/** Trạng thái của việc cập nhật app. */
sealed interface AppUpdateState {
    /** Chưa kiểm tra, hoặc lần tự kiểm tra gần nhất không có gì để báo. */
    data object Idle : AppUpdateState

    /** Đang hỏi máy chủ. */
    data object Checking : AppUpdateState

    /** Bản đang cài là bản mới nhất. */
    data object UpToDate : AppUpdateState

    /** Người dùng bấm kiểm tra nhưng không hỏi được máy chủ. */
    data class CheckFailed(val reason: AppUpdateError) : AppUpdateState

    /** Có bản mới, chưa tải. */
    data class Available(val update: AppUpdate) : AppUpdateState

    /** Đang tải; [percent] từ 0 đến 100. */
    data class Downloading(val update: AppUpdate, val percent: Int) : AppUpdateState

    /** Đã tải và kiểm tra xong, chờ cài [file]. */
    data class Ready(val update: AppUpdate, val file: File) : AppUpdateState

    /** Tải không xong, có thể thử lại. */
    data class DownloadFailed(val update: AppUpdate, val reason: AppUpdateError) : AppUpdateState
}
