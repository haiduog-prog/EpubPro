package com.epubpro.core.storage

import com.epubpro.domain.model.Book
import org.junit.Assert.assertEquals
import org.junit.Test

/** Kiểm tra thông tin sách do người dùng tự sửa không bị bản truyện mới ghi đè. */
class EditedBookStoreTest {
    private val store = EditedBookStore(InMemoryPreferences())
    private val current = Book("a", "Tên tự đặt", "Tác giả tự đặt", "bia-tu-chon.jpg", "cu.epub", 1, 2, totalChapters = 10)
    private val parsed = Book("moi", "Tên trong file", "Tác giả trong file", "bia-moi.jpg", "moi.epub", 3, 4, totalChapters = 12)

    /** Chưa sửa gì thì dùng hết thông tin của bản mới. */
    @Test
    fun untouchedBookTakesTheNewDetails() {
        store.mark("b", names = true, cover = true)

        assertEquals(parsed, store.keepEdits(parsed, current))
    }

    /** Sửa phần nào thì giữ phần đó; file và số chương luôn theo bản mới. */
    @Test
    fun onlyEditedPartsAreKept() {
        store.mark("a", names = true, cover = false)
        assertEquals(parsed.copy(title = current.title, author = current.author), store.keepEdits(parsed, current))

        store.mark("a", names = false, cover = true)
        assertEquals(
            parsed.copy(title = current.title, author = current.author, coverPath = current.coverPath),
            store.keepEdits(parsed, current)
        )

        store.clear("a")
        assertEquals(parsed, store.keepEdits(parsed, current))
    }

    /** Ảnh chụp lớn được thu nhỏ nhưng vẫn đủ nét, ảnh nhỏ giữ nguyên. */
    @Test
    fun coverIsShrunkButStaysSharp() {
        assertEquals(4, coverSampleSize(4000, 3000))
        assertEquals(1, coverSampleSize(800, 1100))
        assertEquals(1, coverSampleSize(100, 100))
    }
}
