package com.epubpro.core.reader.tts.scene

import android.media.MediaPlayer
import android.util.Log
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.mockito.MockedStatic
import org.mockito.Mockito.mockStatic
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import java.io.IOException

/** Kiểm tra vòng đời MediaPlayer: không phát sau khi đã tắt và không để sót trình phát nào. */
@OptIn(ExperimentalCoroutinesApi::class)
class SceneMusicPlayerTest {

    private val players = mutableListOf<MediaPlayer>()
    private val ready = mutableListOf<String>()
    private val failed = mutableListOf<String>()
    private lateinit var log: MockedStatic<Log>

    /** `Log` của android.jar trong unit test luôn ném lỗi nên phải thay bằng bản giả. */
    @Before
    fun setUp() {
        log = mockStatic(Log::class.java)
    }

    /** Trả lại `Log` cho các ca kiểm thử khác. */
    @After
    fun tearDown() = log.close()

    /**
     * Tạo trình phát nhạc với MediaPlayer giả; file tên "bad" không mở được.
     *
     * @return Trình phát cần kiểm tra.
     */
    private fun TestScope.music() = SceneMusicPlayer(
        setSource = { _, uri -> if (uri == "bad") throw IOException() },
        onReady = { ready.add(it) },
        onFailed = { failed.add(it) },
        newPlayer = { mock<MediaPlayer>().also(players::add) },
        mainDispatcher = UnconfinedTestDispatcher(testScheduler),
        ioDispatcher = StandardTestDispatcher(testScheduler)
    ).apply { setVolume(100) }

    /**
     * Báo một trình phát đã chuẩn bị xong.
     *
     * @param player Trình phát giả.
     */
    private fun prepared(player: MediaPlayer) {
        val listener = argumentCaptor<MediaPlayer.OnPreparedListener>()
        verify(player).setOnPreparedListener(listener.capture())
        listener.firstValue.onPrepared(player)
    }

    @Test
    fun `cut before the file is ready never starts it`() = runTest {
        val music = music()
        music.play("a")
        runCurrent()

        music.cut()
        prepared(players.single())

        verify(players.single(), never()).start()
        verify(players.single(), times(1)).release()
        assertEquals(emptyList<String>(), ready)
    }

    @Test
    fun `cut while the file is still opening releases it`() = runTest {
        val music = music()
        music.play("a")

        music.cut()
        runCurrent()

        players.forEach { verify(it, times(1)).release() }
        players.forEach { verify(it, never()).prepareAsync() }
    }

    @Test
    fun `changing tracks fades and releases the old one`() = runTest {
        val music = music()
        music.play("a")
        runCurrent()
        prepared(players[0])
        advanceTimeBy(2_000)

        music.play("b")
        runCurrent()
        verify(players[0], never()).release()
        prepared(players[1])
        advanceTimeBy(2_000)

        verify(players[0], times(1)).release()
        verify(players[1], never()).release()
        assertEquals(listOf("a", "b"), ready)
    }

    @Test
    fun `a new track that cannot open still lets the old one fade out`() = runTest {
        val music = music()
        music.play("a")
        runCurrent()
        prepared(players[0])
        advanceTimeBy(2_000)

        music.play("bad")
        runCurrent()
        music.fadeOut()
        advanceTimeBy(2_000)

        assertEquals(listOf("bad"), failed)
        players.forEach { verify(it, times(1)).release() }
    }

    @Test
    fun `a fading track called again keeps the same player`() = runTest {
        val music = music()
        music.play("a")
        runCurrent()
        prepared(players[0])
        advanceTimeBy(2_000)

        music.fadeOut()
        advanceTimeBy(300)
        music.play("a")
        advanceTimeBy(3_000)

        assertEquals(1, players.size)
        verify(players[0], never()).release()
    }

    @Test
    fun `release lets a fade finish and closes everything`() = runTest {
        val music = music()
        music.play("a")
        runCurrent()
        prepared(players[0])
        advanceTimeBy(2_000)

        music.fadeOut()
        music.release()
        verify(players[0], never()).release()
        advanceTimeBy(2_000)

        verify(players[0], times(1)).release()
        music.play("b")
        runCurrent()
        assertEquals(1, players.size)
    }
}
