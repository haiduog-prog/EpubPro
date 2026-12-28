package com.epubpro.core.storage

import android.content.Context
import com.epubpro.domain.model.MissedSentence
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock

/** Kiểm thử danh sách câu cần nghe bù: không trùng, xếp theo sách và hết khi đã nghe được. */
class MissedSentenceStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val store by lazy { MissedSentenceStore(mock<Context> { on { filesDir } doReturn folder.root }) }

    private fun sentence(chapter: Int, paragraph: Int, fraction: Float = 0f, at: Long = 1L) =
        MissedSentence(at, chapter, "Chương ${chapter + 1}", paragraph, fraction, "câu $chapter-$paragraph")

    @Test
    fun keepsSentencesInBookOrderWithoutDuplicates() = runBlocking {
        store.add("a", sentence(2, 1)).join()
        store.add("a", sentence(1, 9, at = 2L)).join()
        store.add("a", sentence(1, 9, 0.4f, at = 3L)).join()
        store.add("a", sentence(2, 1, at = 4L)).join()
        store.add("online:b", sentence(0, 0)).join()

        val saved = store.observe("a").first()
        assertEquals(listOf(1 to 0f, 1 to 0.4f, 2 to 0f), saved.map { it.chapterIndex to it.fraction })
        assertEquals("câu 2-1", saved.last().text)
        assertEquals(1, store.observe("online:b").first().size)
    }

    @Test
    fun heardSentenceLeavesTheList() = runBlocking {
        store.add("a", sentence(1, 3, 0.25f)).join()
        store.add("a", sentence(1, 4)).join()
        store.remove("a", 1, 3, 0f).join()
        assertEquals("Câu khác trong cùng đoạn không bị xóa theo", 2, store.observe("a").first().size)
        store.remove("a", 1, 3, 0.25f).join()
        store.remove("a", 1, 4, 0f).join()
        assertTrue(store.observe("a").first().isEmpty())
        assertTrue("Không để lại file rỗng", folder.root.walkTopDown().none { it.isFile })
    }

    /** Dừng vì ba lỗi liền: câu vừa ghi bị bỏ ngay sau đó, không được ghi lại sau khi đã bỏ. */
    @Test
    fun quickEditsRunInTheOrderTheyWereCalled() = runBlocking {
        repeat(200) { round ->
            store.add("a", sentence(1, round))
            store.remove("a", 1, round, 0f)
        }
        store.add("a", sentence(9, 9)).join()
        assertEquals(listOf(9), store.observe("a").first().map { it.chapterIndex })
        store.add("a", sentence(9, 10))
        store.clear("a")
        assertTrue("Xóa sách thì việc ghi gọi trước đó cũng bị xóa theo", store.observe("a").first().isEmpty())
    }

    @Test
    fun clearsAndSurvivesBrokenFile() = runBlocking {
        store.add("a", sentence(1, 3)).join()
        folder.root.walkTopDown().single { it.isFile }.writeText("[{hỏng")
        assertTrue(store.observe("a").first().isEmpty())
        store.add("a", sentence(1, 4)).join()
        assertEquals(1, store.observe("a").first().size)
        store.clear("a")
        assertTrue(store.observe("a").first().isEmpty())
    }
}
