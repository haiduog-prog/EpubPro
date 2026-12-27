package com.epubpro.core.reader.tts.scene

import com.epubpro.domain.model.SceneMood
import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.model.TtsPlayerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Kiểm tra lúc nào nhạc nền phát, đổi và tắt. */
class SceneMusicDirectorTest {

    private val director = SceneMusicDirector()
    private val tracks = mapOf(SceneMood.CALM to "calm", SceneMood.BATTLE to "battle")

    private val speaking = SceneVoice.Speaking(overdueAtMs = 1_000_000)

    private fun decide(
        voice: SceneVoice = speaking,
        scene: SceneMood? = SceneMood.CALM,
        nowMs: Long = 0L,
        enabled: Boolean = true,
        available: Map<SceneMood, String> = tracks
    ) = director.decide(enabled, voice, scene, available, nowMs)

    private val chunk = TtsChunk(id = 0, paragraphIndex = 0, text = "a")
    private val preparing = TtsPlayerState.Preparing("b", 0, 0, 1, chunk)

    private fun voiceOf(
        state: TtsPlayerState,
        playWhenReady: Boolean = true,
        previewing: Boolean = false,
        fadesWhenIdle: Boolean = false
    ) = sceneVoiceOf(state, playWhenReady, previewing, fadesWhenIdle, overdueAtMs = 7)

    @Test
    fun `player states map to cut, fade or keep`() {
        val cut = SceneVoice.Stopped(fades = false)
        val fade = SceneVoice.Stopped(fades = true)

        assertEquals(SceneVoice.Speaking(7), voiceOf(TtsPlayerState.Playing("b", 0, 0, 1, chunk, 0, 0)))
        assertEquals(SceneVoice.Pending, voiceOf(preparing))
        assertEquals(SceneVoice.Pending, voiceOf(TtsPlayerState.Loading))
        // Bấm dừng lúc đang sang chương: trạng thái vẫn Loading, chỉ cờ đổi.
        assertEquals(cut, voiceOf(TtsPlayerState.Loading, playWhenReady = false))
        assertEquals(cut, voiceOf(TtsPlayerState.Paused("b", 0, 0, 1, chunk)))
        assertEquals(cut, voiceOf(preparing, previewing = true))
        assertEquals(cut, voiceOf(TtsPlayerState.Idle))
        assertEquals(fade, voiceOf(TtsPlayerState.Idle, fadesWhenIdle = true))
        assertEquals(fade, voiceOf(TtsPlayerState.Completed("b", 0)))
        assertEquals(fade, voiceOf(TtsPlayerState.Error("x", "b")))
    }

    @Test
    fun `music starts only when the voice really speaks`() {
        assertEquals(SceneMusicCommand.Hold, decide(voice = SceneVoice.Pending))
        assertEquals(SceneMusicCommand.Play("calm"), decide())
        assertEquals(SceneMusicCommand.Hold, decide(voice = SceneVoice.Pending, nowMs = 100))
        assertEquals(SceneMusicCommand.Hold, decide(nowMs = 200))
        assertEquals(1_005_000L, director.recheckAtMs)
    }

    @Test
    fun `an unscored chapter keeps what is playing`() {
        assertEquals(SceneMusicCommand.Hold, decide(scene = null))
        decide()
        assertEquals(SceneMusicCommand.Hold, decide(scene = null, nowMs = 90_000))
    }

    @Test
    fun `stops cut or fade and resume starts again`() {
        listOf(false to SceneMusicCommand.Cut, true to SceneMusicCommand.FadeOut).forEach { (fades, command) ->
            assertEquals(SceneMusicCommand.Play("calm"), decide())
            assertEquals(command, decide(voice = SceneVoice.Stopped(fades)))
        }
        assertEquals(SceneMusicCommand.Play("calm"), decide())
    }

    @Test
    fun `five silent seconds fade the music out until the voice returns`() {
        decide()
        assertEquals(SceneMusicCommand.Hold, decide(voice = SceneVoice.Pending, nowMs = 10_000))
        assertEquals(15_000L, director.recheckAtMs)
        assertEquals(SceneMusicCommand.Hold, decide(voice = SceneVoice.Pending, nowMs = 14_999))
        assertEquals(SceneMusicCommand.FadeOut, decide(voice = SceneVoice.Pending, nowMs = 15_000))
        assertNull(director.recheckAtMs)
        assertEquals(SceneMusicCommand.Play("calm"), decide(nowMs = 16_000))
    }

    @Test
    fun `a voice stuck in the middle of a sentence fades the music out`() {
        val stuck = SceneVoice.Speaking(overdueAtMs = 8_000)
        decide(voice = stuck)
        assertEquals(13_000L, director.recheckAtMs)

        assertEquals(SceneMusicCommand.Hold, decide(voice = stuck, nowMs = 12_999))
        assertEquals(SceneMusicCommand.FadeOut, decide(voice = stuck, nowMs = 13_000))
        assertEquals(SceneMusicCommand.Hold, decide(voice = stuck, nowMs = 14_000))
        assertNull(director.recheckAtMs)
        assertEquals(SceneMusicCommand.Play("calm"), decide(nowMs = 15_000))
    }

    @Test
    fun `waiting for the next sentence counts from now, not from the overdue time`() {
        decide(voice = SceneVoice.Speaking(overdueAtMs = 60_000))

        assertEquals(SceneMusicCommand.Hold, decide(voice = SceneVoice.Pending, nowMs = 3_000))
        assertEquals(8_000L, director.recheckAtMs)
    }

    @Test
    fun `the track changes only after a minute`() {
        decide()

        assertEquals(SceneMusicCommand.Hold, decide(scene = SceneMood.BATTLE, nowMs = 59_999))
        assertEquals(SceneMusicCommand.Play("battle"), decide(scene = SceneMood.BATTLE, nowMs = 60_000))
        assertEquals(SceneMusicCommand.Hold, decide(scene = SceneMood.CALM, nowMs = 100_000))
    }

    @Test
    fun `a mood without music is silent`() {
        assertEquals(SceneMusicCommand.Hold, decide(scene = SceneMood.SAD))
        decide()
        assertEquals(SceneMusicCommand.FadeOut, decide(scene = SceneMood.SAD, nowMs = 60_000))
    }

    @Test
    fun `changing or removing the playing file applies at once`() {
        decide()

        assertEquals(
            SceneMusicCommand.Play("new"),
            decide(nowMs = 1_000, available = mapOf(SceneMood.CALM to "new"))
        )
        assertEquals(SceneMusicCommand.FadeOut, decide(nowMs = 2_000, available = emptyMap()))
    }

    @Test
    fun `turning the feature off cuts immediately`() {
        decide()

        assertEquals(SceneMusicCommand.Cut, decide(enabled = false))
        assertEquals(SceneMusicCommand.Play("calm"), decide())
    }
}
