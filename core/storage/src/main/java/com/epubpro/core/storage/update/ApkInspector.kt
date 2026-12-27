package com.epubpro.core.storage.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile
import javax.inject.Inject

/**
 * Những gì cần biết về một gói cài đặt để quyết định có được nâng cấp app này hay không.
 *
 * @property packageName Tên gói.
 * @property versionCode Mã phiên bản.
 * @property signers SHA-256 các chứng chỉ đã ký gói.
 * @property runsOnThisDevice `false` nếu thư viện native trong gói không có bản cho máy này.
 */
data class ApkIdentity(
    val packageName: String,
    val versionCode: Long,
    val signers: Set<String>,
    val runsOnThisDevice: Boolean = true
)

/**
 * Đọc thông tin gói của app đang cài và của file APK tải về.
 *
 * @param context Context của ứng dụng.
 */
open class ApkInspector @Inject constructor(@ApplicationContext private val context: Context) {

    /**
     * Đọc thông tin của chính app đang chạy.
     *
     * @return Tên gói, phiên bản và chữ ký đang cài.
     */
    open fun installed(): ApkIdentity =
        identityOf(context.packageManager.getPackageInfo(context.packageName, SIGNING_FLAGS), runsOnThisDevice = true)

    /**
     * Đọc thông tin của một file APK. Android tự kiểm tra chữ ký khớp nội dung khi cài; ở đây chỉ lấy chứng chỉ để
     * so với app đang cài và báo sớm.
     *
     * @param file File APK.
     * @return Thông tin gói, hoặc `null` nếu file không phải APK đọc được.
     */
    open fun inspect(file: File): ApkIdentity? {
        val info = context.packageManager.getPackageArchiveInfo(file.path, SIGNING_FLAGS) ?: return null
        return identityOf(info, supportsDeviceAbi(file))
    }

    /**
     * Gom các trường cần dùng từ [PackageInfo].
     *
     * @param info Thông tin gói đọc với [SIGNING_FLAGS].
     * @param runsOnThisDevice Kết quả kiểm tra thư viện native.
     * @return Thông tin gói rút gọn.
     */
    private fun identityOf(info: PackageInfo, runsOnThisDevice: Boolean): ApkIdentity {
        @Suppress("DEPRECATION")
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners
        } else {
            info.signatures
        }
        return ApkIdentity(
            packageName = info.packageName,
            versionCode = PackageInfoCompat.getLongVersionCode(info),
            signers = signatures.orEmpty().map { sha256Hex(it.toByteArray()) }.toSet(),
            runsOnThisDevice = runsOnThisDevice
        )
    }

    /**
     * Kiểm tra APK có thư viện native cho loại chip của máy.
     *
     * @param file File APK.
     * @return `true` nếu có bản phù hợp, hoặc APK không chứa thư viện native.
     */
    private fun supportsDeviceAbi(file: File): Boolean {
        val abis = ZipFile(file).use { zip ->
            zip.entries().asSequence()
                .map { it.name }
                .filter { it.startsWith("lib/") }
                .map { it.removePrefix("lib/").substringBefore('/') }
                .toSet()
        }
        return abis.isEmpty() || Build.SUPPORTED_ABIS.any(abis::contains)
    }

    private companion object {
        @Suppress("DEPRECATION")
        val SIGNING_FLAGS: Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }

        /**
         * Tính SHA-256 của một chứng chỉ.
         *
         * @param bytes Nội dung chứng chỉ.
         * @return Mã băm dạng hex chữ thường.
         */
        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).toHex()
    }
}

/** Đổi mảng byte thành chuỗi hex chữ thường. */
internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
