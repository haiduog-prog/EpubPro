package com.epubpro.core.reader.tts

import android.database.SQLException
import com.epubpro.domain.model.Bookmark
import com.epubpro.domain.repository.BookmarkRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** Kiểm thử lưu dấu trang bằng tai nghe. */
class HeadsetBookmarkerTest {
    private val saved = mutableListOf<Bookmark>()
    private var fails = false
    private val repository = mock<BookmarkRepository>().also { repository ->
        whenever(repository.getBookmarksForBook(any())).thenAnswer {
            flow {
                val current = saved.toList()
                yield()
                emit(current)
            }
        }
        runBlocking {
            whenever(repository.addBookmark(any())).doSuspendableAnswer {
                if (fails) throw SQLException("đầy")
                yield()
                saved += it.getArgument<Bookmark>(0)
            }
        }
    }
    private val marker = HeadsetBookmarker(repository)

    private fun bookmark(id: String, cfi: String = "p:3") = Bookmark(id, "a", 1, "Chương 2", cfi, createdAt = 1L)

    @Test
    fun twoQuickPressesLeaveOneBookmark() = runBlocking {
        val results = listOf("x", "y").map { async { marker.save(bookmark(it)) } }.awaitAll()
        assertEquals(listOf(true, true), results)
        assertEquals(listOf("x"), saved.map { it.id })
        assertTrue(marker.save(bookmark("z", cfi = "p:4")))
        assertEquals(2, saved.size)
    }

    @Test
    fun aFailedWriteIsReportedAndDoesNotBlockTheNextOne() = runBlocking {
        fails = true
        assertFalse(marker.save(bookmark("x")))
        fails = false
        assertTrue(marker.save(bookmark("y")))
        assertEquals(listOf("y"), saved.map { it.id })
    }
}
