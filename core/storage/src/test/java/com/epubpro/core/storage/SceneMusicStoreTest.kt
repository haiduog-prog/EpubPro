package com.epubpro.core.storage

import android.content.Context
import com.epubpro.core.storage.bookbible.InMemorySharedPreferences
import com.epubpro.domain.model.SceneMood
import com.epubpro.domain.model.SceneMusicSettings
import com.epubpro.domain.model.SceneTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock

/** Kiểm tra lưu cài đặt nhạc nền và giữ, trả quyền đọc file. */
@OptIn(ExperimentalCoroutinesApi::class)
class SceneMusicStoreTest {

    private class FakeAccess : SceneTrackAccess {
        val kept = mutableListOf<String>()
        val released = mutableListOf<String>()
        override fun keep(uri: String) { kept.add(uri) }
        override fun release(uri: String) { released.add(uri) }
        override fun nameOf(uri: String): String = "$uri.mp3"
    }

    private val prefs = InMemorySharedPreferences()
    private val context: Context = mock { on { getSharedPreferences(any(), any()) } doReturn prefs }
    private val access = FakeAccess()

    private fun store() = SceneMusicStore(context, access, Dispatchers.Unconfined)

    @Test
    fun `defaults are off and quiet`() {
        assertEquals(SceneMusicSettings(isEnabled = false, volumePercent = 20), store().settings.value)
    }

    @Test
    fun `settings survive a reload`() = runTest {
        store().apply {
            setEnabled(true)
            setVolume(150)
            setTrack(SceneMood.SAD, "content://a")
            markUnreadable("content://a", true)
        }

        assertEquals(
            SceneMusicSettings(
                isEnabled = true,
                volumePercent = 100,
                tracks = mapOf(SceneMood.SAD to SceneTrack("content://a", "content://a.mp3", isUnreadable = true))
            ),
            store().settings.value
        )
        assertEquals(listOf("content://a"), access.kept)
    }

    @Test
    fun `access is released only when no mood uses the file`() = runTest {
        val store = store()
        store.setTrack(SceneMood.CALM, "content://a")
        store.setTrack(SceneMood.SAD, "content://a")

        store.removeTrack(SceneMood.CALM)
        assertEquals(emptyList<String>(), access.released)

        store.setTrack(SceneMood.SAD, "content://b")
        assertEquals(listOf("content://a"), access.released)

        store.removeTrack(SceneMood.SAD)
        assertEquals(listOf("content://a", "content://b"), access.released)
    }

    @Test
    fun `picking the same file again keeps its access and clears the error`() = runTest {
        val store = store()
        store.setTrack(SceneMood.CALM, "content://a")
        store.markUnreadable("content://a", true)

        store.setTrack(SceneMood.CALM, "content://a")

        assertEquals(false, store.settings.value.tracks.getValue(SceneMood.CALM).isUnreadable)
        assertEquals(emptyList<String>(), access.released)
    }

    @Test
    fun `leaving or picking again while the name is slow keeps the latest choice`() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        val store = SceneMusicStore(context, access, io)

        val first = launch(Dispatchers.Unconfined) { store.setTrack(SceneMood.CALM, "content://a") }
        assertEquals(SceneTrack("content://a"), store.settings.value.tracks[SceneMood.CALM])
        first.cancel()
        launch(Dispatchers.Unconfined) { store.setTrack(SceneMood.CALM, "content://b") }
        advanceUntilIdle()

        assertEquals(SceneTrack("content://b", "content://b.mp3"), store.settings.value.tracks[SceneMood.CALM])
        assertEquals(listOf("content://a"), access.released)
    }
}
