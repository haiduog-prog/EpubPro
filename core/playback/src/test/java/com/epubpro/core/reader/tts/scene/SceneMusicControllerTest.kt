package com.epubpro.core.reader.tts.scene

import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.SceneMood
import com.epubpro.domain.model.SceneMusicSettings
import com.epubpro.domain.model.SceneTrack
import com.epubpro.domain.model.TtsChunk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Kiểm tra việc nối cài đặt, chương và giọng đọc với trình phát. */
@OptIn(ExperimentalCoroutinesApi::class)
class SceneMusicControllerTest {

    private class FakeOutput : SceneMusicOutput {
        val calls = mutableListOf<String>()
        override fun play(uri: String) { calls.add("play $uri") }
        override fun fadeOut() { calls.add("fade") }
        override fun cut() { calls.add("cut") }
        override fun setVolume(percent: Int) = Unit
        override fun setSessionGain(gain: Float) = Unit
        override fun release() { calls.add("release") }
    }

    private val output = FakeOutput()
    private val marked = mutableListOf<Pair<String, Boolean>>()
    private val chunks = listOf(TtsChunk(id = 0, paragraphIndex = 0, text = "Khu vườn yên tĩnh."))
    private val settings = SceneMusicSettings(
        isEnabled = true,
        tracks = mapOf(SceneMood.CALM to SceneTrack("calm"))
    )

    private fun TestScope.controller() = SceneMusicController(
        scope = backgroundScope,
        output = output,
        nowMs = { testScheduler.currentTime },
        markUnreadable = { uri, unreadable -> marked.add(uri to unreadable) },
        computeDispatcher = StandardTestDispatcher(testScheduler)
    )

    @Test
    fun `disabled music never scores the chapter nor plays`() = runTest {
        val controller = controller()
        var filterReads = 0

        controller.onSettings(SceneMusicSettings(tracks = settings.tracks))
        controller.onChapter(chunks) {
            filterReads++
            ContentFilterPreferences()
        }
        controller.onVoice(SceneVoice.Speaking(overdueAtMs = 1_000_000), 0)
        runCurrent()

        assertEquals(0, filterReads)
        assertEquals(emptyList<String>(), output.calls.filter { it.startsWith("play") })
    }

    @Test
    fun `plays once the chapter is scored and fades after five silent seconds`() = runTest {
        val controller = controller()
        controller.onSettings(settings)
        controller.onChapter(chunks) { ContentFilterPreferences() }
        controller.onVoice(SceneVoice.Speaking(overdueAtMs = 1_000_000), 0)
        runCurrent()
        assertEquals("play calm", output.calls.last())

        controller.onVoice(SceneVoice.Pending, 0)
        advanceTimeBy(5_001)

        assertEquals("fade", output.calls.last())
    }

    @Test
    fun `an unreadable file is reported and not retried until picked again`() = runTest {
        val controller = controller()
        controller.onSettings(settings)
        controller.onChapter(chunks) { ContentFilterPreferences() }
        controller.onVoice(SceneVoice.Speaking(overdueAtMs = 1_000_000), 0)
        runCurrent()

        controller.onUnreadable("calm")
        controller.onSettings(settings.copy(tracks = mapOf(SceneMood.CALM to SceneTrack("calm", isUnreadable = true))))
        controller.onVoice(SceneVoice.Speaking(overdueAtMs = 1_000_000), 0)

        assertEquals(listOf("calm" to true), marked)
        assertEquals(1, output.calls.count { it == "play calm" })

        controller.onSettings(settings)

        assertEquals(2, output.calls.count { it == "play calm" })
    }

    @Test
    fun `a file that failed is tried again after the book ends`() = runTest {
        val controller = controller()
        controller.onSettings(settings)
        controller.onChapter(chunks) { ContentFilterPreferences() }
        controller.onVoice(SceneVoice.Speaking(overdueAtMs = 1_000_000), 0)
        runCurrent()
        controller.onUnreadable("calm")

        controller.onVoice(SceneVoice.Stopped(fades = true), 0)
        controller.onVoice(SceneVoice.Speaking(overdueAtMs = 1_000_000), 0)

        assertEquals(2, output.calls.count { it == "play calm" })
    }
}
