package com.epubpro.core.storage

import android.content.Context
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import java.io.File
import java.io.IOException

/** Kiểm thử danh sách gợi ý đã bỏ qua. */
class DismissedSuggestionStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    /**
     * Tạo kho mới trên cùng thư mục, như khi mở lại app.
     *
     * @return Kho gợi ý đã bỏ qua.
     */
    private fun store() = DismissedSuggestionStore(mock<Context> { on { filesDir } doReturn folder.root })

    private val first = DismissedSuggestion("Cầu phiếu", false)
    private val second = DismissedSuggestion("Phiếu \\d+", true)

    @Test
    fun addsWithoutRepeatingAndClears() = runBlocking {
        store().add("a", listOf(first))
        store().add("a", listOf(first, second))

        assertEquals(listOf(first, second), store().read("a"))
        store().clear("a")
        assertTrue(store().read("a").isEmpty())
    }

    @Test
    fun keepsGoodEntriesNextToABrokenOne() = runBlocking {
        store().add("a", listOf(first))
        val file = File(folder.root, "dismissed_suggestions/a.json")
        file.writeText(file.readText().replaceFirst("[", "[{},"))
        store().add("a", listOf(second))

        assertEquals(listOf(first, second), store().read("a"))
    }

    @Test
    fun readsOldFilesAsJunkAndKeepsTheReadingFlag() = runBlocking {
        val file = File(folder.root, "dismissed_suggestions/a.json")
        file.parentFile?.mkdirs()
        file.writeText("""[{"pattern":"Cầu phiếu","regex":false}]""")
        val reading = DismissedSuggestion("BOSS", isRegex = false, isReading = true)
        store().add("a", listOf(reading))

        assertEquals(listOf(first, reading), store().read("a"))
    }

    @Test
    fun neverOverwritesAListItCouldNotRead() = runBlocking {
        // Thư mục trùng tên: có tồn tại nhưng đọc sẽ ném IOException.
        val unreadable = File(folder.root, "dismissed_suggestions/a.json").apply { mkdirs() }
        val kept = File(unreadable, "x").apply { writeText("giữ") }

        assertTrue(runCatching { store().add("a", listOf(first)) }.exceptionOrNull() is IOException)
        assertTrue(kept.exists())
    }
}
