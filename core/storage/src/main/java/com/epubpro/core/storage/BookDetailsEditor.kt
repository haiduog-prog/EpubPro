package com.epubpro.core.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import com.epubpro.domain.model.Book
import com.epubpro.domain.repository.BookRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.inject.Inject

/** Sửa tên sách, tác giả và ảnh bìa hiện trong app. File sách không bị đổi. */
class BookDetailsEditor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val books: BookRepository,
    private val storage: EpubStorageManager,
    private val editedBooks: EditedBookStore
) {
    /**
     * Lưu thông tin người dùng vừa sửa và nhớ lại để lần cập nhật truyện sau không ghi đè.
     *
     * @param bookId Mã sách.
     * @param title Tên sách mới, không rỗng.
     * @param author Tác giả mới, rỗng nếu không rõ.
     * @param coverUri Ảnh bìa mới, `null` để giữ bìa đang có.
     * @return Sách sau khi sửa, `null` nếu sách không còn trên kệ.
     * @throws IOException Nếu không đọc được ảnh hoặc không ghi được bìa; khi đó thông tin cũ còn nguyên.
     */
    suspend fun update(bookId: String, title: String, author: String, coverUri: Uri?): Book? = withContext(Dispatchers.IO) {
        val book = books.getBookById(bookId) ?: return@withContext null
        val newCover = coverUri?.let { storage.saveCustomCover(bookId, readCover(it)) }
        // Để trống tác giả của sách vốn không rõ tác giả thì không phải là sửa.
        val namesChanged = title != book.title || author != book.displayAuthor
        editedBooks.mark(bookId, names = namesChanged, cover = newCover != null)
        val edited = book.copy(
            title = title,
            author = if (namesChanged) author else book.author,
            coverPath = newCover ?: book.coverPath
        )
        books.updateDetails(bookId, edited.title, edited.author, edited.coverPath)
        if (newCover != null) storage.deleteCoverFile(book.coverPath)
        edited
    }

    /**
     * Đọc ảnh người dùng chọn, xoay đúng chiều và thu nhỏ về cỡ bìa.
     *
     * @param uri Ảnh do trình chọn ảnh trả về.
     * @return Dữ liệu JPEG.
     * @throws IOException Nếu không mở hoặc không giải mã được ảnh.
     */
    private fun readCover(uri: Uri): ByteArray {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IOException("Không mở được ảnh")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val options = BitmapFactory.Options().apply {
            inSampleSize = coverSampleSize(bounds.outWidth, bounds.outHeight)
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            ?: throw IOException("Không giải mã được ảnh")
        val rotation = runCatching { ExifInterface(ByteArrayInputStream(bytes)).rotationDegrees() }.getOrDefault(0f)
        val upright = if (rotation == 0f) decoded else Bitmap.createBitmap(
            decoded, 0, 0, decoded.width, decoded.height, Matrix().apply { postRotate(rotation) }, true
        )
        return ByteArrayOutputStream().use { output ->
            upright.compress(Bitmap.CompressFormat.JPEG, COVER_JPEG_QUALITY, output)
            output.toByteArray()
        }
    }

    /**
     * Góc cần xoay để ảnh chụp đứng đúng chiều.
     *
     * @return Số độ theo chiều kim đồng hồ.
     */
    private fun ExifInterface.rotationDegrees(): Float =
        when (getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }

    private companion object {
        const val COVER_JPEG_QUALITY = 88
    }
}

/** Cạnh ngắn nhỏ nhất giữ lại khi thu ảnh bìa, đủ nét cho thẻ sách, màn nghe và thông báo. */
private const val MIN_COVER_SHORT_SIDE = 600

/**
 * Tính tỉ lệ thu nhỏ khi giải mã ảnh bìa.
 *
 * @param width Chiều rộng ảnh gốc.
 * @param height Chiều cao ảnh gốc.
 * @return Lũy thừa của 2 lớn nhất mà cạnh ngắn vẫn còn ít nhất [MIN_COVER_SHORT_SIDE] điểm ảnh; 1 nếu ảnh đã nhỏ.
 */
internal fun coverSampleSize(width: Int, height: Int): Int {
    var sample = 1
    while (minOf(width, height) / (sample * 2) >= MIN_COVER_SHORT_SIDE) sample *= 2
    return sample
}
