package com.epubpro.core.storage

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Nhớ mỗi file trong thư viện được tạo từ file gốc nào, để mở lại đúng file gốc đó thì không thêm bản thứ hai.
 *
 * Ghi theo tên file trong thư viện chứ không theo ID sách: nhập đè thất bại thì sách vẫn trỏ file cũ, nên dấu của
 * file mới không bị gán nhầm cho nội dung cũ.
 *
 * @param prefs Nơi lưu, khóa là tên file trong thư viện, giá trị là dấu của file gốc.
 */
@Singleton
class ImportedSourceStore internal constructor(private val prefs: SharedPreferences) {

    @Inject
    constructor(@ApplicationContext context: Context) : this(
        context.getSharedPreferences("imported_sources", Context.MODE_PRIVATE)
    )

    /**
     * Ghi nhận file trong thư viện được tạo từ file gốc nào.
     *
     * @param libraryFile File đích trong thư viện, có thể chưa được tạo.
     * @param fingerprint Dấu của file gốc, lấy từ [fingerprintOf].
     */
    fun remember(libraryFile: File, fingerprint: String) = prefs.edit { putString(libraryFile.name, fingerprint) }

    /**
     * Tìm các file trong thư viện được tạo từ file gốc này.
     *
     * @param fingerprint Dấu của file gốc.
     * @return Tên file; có thể gồm file đã bị xóa hoặc chưa từng nhập xong, nơi gọi phải đối chiếu với kệ sách.
     */
    fun libraryFileNames(fingerprint: String): Set<String> = prefs.all.filterValues { it == fingerprint }.keys

    /**
     * Tính dấu SHA-256 của toàn bộ nội dung file. Gọi trên dispatcher I/O.
     *
     * @param file File cần tính.
     * @return Chuỗi hex.
     * @throws java.io.IOException Nếu không đọc được file.
     */
    fun fingerprintOf(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val BUFFER_BYTES = 256 * 1024
    }
}
