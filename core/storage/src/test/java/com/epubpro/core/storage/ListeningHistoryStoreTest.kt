package com.epubpro.core.storage

import android.content.Context
import com.epubpro.domain.model.ListeningMark
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import java.io.File

/** Kiểm thử lưu lịch sử nghe. */
class ListeningHistoryStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    /**
     * Tạo kho mới trên cùng thư mục, như khi mở lại app.
     *
     * @return Kho lịch sử nghe.
     */
    private fun store(): ListeningHistoryStore = ListeningHistoryStore(mock<Context> { on { filesDir } doReturn folder.root })

    /**
     * Tạo một mốc thử.
     *
     * @param at Giờ ghi.
     * @return Mốc nghe.
     */
    private fun mark(at: Int) = ListeningMark(at.toLong(), at, at * 2, 0.25f, "Câu “$at”\nxuống dòng")

    @Test
    fun keepsMarksOfEachBookAcrossRestarts() = runBlocking {
        val store = store()
        store.record("ONLINE_NOVEL:a/b", mark(1)).join()
        store.record("ONLINE_NOVEL:a/b", mark(2)).join()
        store.record("khac.epub", mark(3)).join()

        assertEquals(listOf(mark(1), mark(2)), store().read("ONLINE_NOVEL:a/b"))
        store.clear("ONLINE_NOVEL:a/b")
        assertTrue(store().read("ONLINE_NOVEL:a/b").isEmpty())
        assertEquals(listOf(mark(3)), store().read("khac.epub"))
    }

    @Test
    fun dropsTheOldestMarks() = runBlocking {
        val store = store()
        List(125) { store.record("a", mark(it)) }.forEach { it.join() }

        assertEquals((5 until 125).map(::mark), store.read("a"))
    }

    @Test
    fun saysWhetherTheMarkWasReallySaved() = runBlocking {
        val store = store()
        assertTrue(store.record("a", mark(1)).await())
        val changes = store.changes.value

        // Chỗ của thư mục bị một file chiếm nên không ghi được.
        File(folder.root, "listening_history").deleteRecursively()
        File(folder.root, "listening_history").writeText("")
        assertFalse(store.record("a", mark(2)).await())
        assertEquals(changes, store.changes.value)
    }

    @Test
    fun startsOverWhenTheFileIsBroken() = runBlocking {
        File(folder.root, "listening_history").mkdirs()
        File(folder.root, "listening_history/a.json").writeText("[{")

        assertTrue(store().read("a").isEmpty())
        store().record("a", mark(1)).join()
        assertEquals(listOf(mark(1)), store().read("a"))
    }
}
