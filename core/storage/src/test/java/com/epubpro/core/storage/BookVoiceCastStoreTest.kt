package com.epubpro.core.storage

import android.content.Context
import com.epubpro.domain.model.CharacterVoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import java.io.File
import java.io.IOException

/** Kiểm thử lưu bảng giọng nhân vật. */
class BookVoiceCastStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    /**
     * Tạo kho mới trên cùng thư mục, như khi mở lại app.
     *
     * @return Kho bảng giọng.
     */
    private fun store(): BookVoiceCastStore = BookVoiceCastStore(mock<Context> { on { filesDir } doReturn folder.root })

    private val cast = listOf(CharacterVoice("Lâm Phong", listOf("Phong ca"), "vieneu:a"), CharacterVoice("Tô Nhi"))

    @Test
    fun keepsTheCastOfEachBookAcrossRestarts() = runBlocking {
        store().write("ONLINE_NOVEL:a/b", cast)
        store().write("khac.epub", cast.take(1))

        assertEquals(cast, store().read("ONLINE_NOVEL:a/b"))
        store().clear("ONLINE_NOVEL:a/b")
        assertTrue(store().read("ONLINE_NOVEL:a/b").isEmpty())
        assertEquals(cast.take(1), store().read("khac.epub"))
    }

    @Test
    fun startsOverWhenTheFileIsBroken() = runBlocking {
        File(folder.root, "voice_cast").mkdirs()
        File(folder.root, "voice_cast/a.json").writeText("[{")

        assertTrue(store().read("a").isEmpty())
        store().write("a", cast)
        assertEquals(cast, store().read("a"))
    }

    @Test
    fun keepsGoodEntriesNextToABrokenOne() = runBlocking {
        store().write("a", cast)
        val file = File(folder.root, "voice_cast/a.json")
        file.writeText(file.readText().replaceFirst("[", "[{},"))

        assertEquals(cast, store().read("a"))
    }

    @Test
    fun neverOverwritesACastItCouldNotRead() = runBlocking {
        // Thư mục trùng tên: có tồn tại nhưng đọc sẽ ném IOException.
        val unreadable = File(folder.root, "voice_cast/a.json").apply { mkdirs() }
        val kept = File(unreadable, "x").apply { writeText("giữ") }

        assertTrue(runCatching { store().update("a") { cast } }.exceptionOrNull() is IOException)
        assertTrue(kept.exists())
        assertTrue(store().read("a").isEmpty())
    }

    @Test
    fun observeEmitsTheCurrentCastThenEveryChange() = runBlocking {
        val store = store()
        val seen = Channel<List<CharacterVoice>>(Channel.UNLIMITED)
        val job = launch(Dispatchers.Default) { store.observe("a").collect { seen.send(it) } }
        suspend fun next() = withTimeout(5_000) { seen.receive() }

        assertEquals(emptyList<CharacterVoice>(), next())
        store.write("a", cast)
        assertEquals(cast, next())
        store.update("a") { it.drop(1) }
        assertEquals(cast.drop(1), next())
        store.clear("a")
        assertEquals(emptyList<CharacterVoice>(), next())
        job.cancel()
    }
}
