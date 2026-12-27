package com.epubpro.core.reader.tts

import com.epubpro.core.tts.ChunkGap
import com.epubpro.core.tts.PreparedChunk
import com.epubpro.core.tts.TtsVoiceCatalog
import com.epubpro.core.tts.VieNeuDeviceSupportChecker
import com.epubpro.core.tts.VieNeuModelDownloader
import com.epubpro.core.tts.VieNeuPcmPlayer
import com.epubpro.core.tts.VieNeuRuntimeManager
import com.epubpro.core.tts.VieNeuTurboModelDownloader
import com.epubpro.core.tts.VieNeuTurboParams
import com.epubpro.core.tts.VieNeuTurboRuntimeManager
import com.epubpro.core.tts.VieNeuTurboVoice
import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.model.TtsSpeechPart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Test luồng prefetch streaming của [VieNeuTurboTtsEngineWrapper]. */
class VieNeuTurboTtsEngineWrapperTest {

    private lateinit var testDispatcher: ExecutorCoroutineDispatcher

    private class FakeNanoRuntime : VieNeuRuntimeManager(
        assetsJsonProvider = { "{}" },
        downloader = VieNeuModelDownloader { File("build/tmp/vieneu-turbo-test-nano") },
        deviceSupportChecker = VieNeuDeviceSupportChecker(),
    )

    /** Runtime Turbo giả: mỗi lần tổng hợp chạy kịch bản [script] theo số thứ tự lần gọi (bắt đầu từ 1). */
    private class FakeTurboRuntime : VieNeuTurboRuntimeManager(
        officialVoicesJson = { "[]" },
        userVoicesJson = { null },
        downloader = VieNeuTurboModelDownloader(
            modelDirProvider = { File("build/tmp/vieneu-turbo-test") },
            nanoDirProvider = { File("build/tmp/vieneu-turbo-test-nano") },
        ),
        deviceSupportChecker = VieNeuDeviceSupportChecker(),
        nanoRuntime = FakeNanoRuntime(),
    ) {
        val synthCount = AtomicInteger(0)
        val synthesized = CopyOnWriteArrayList<Pair<String, String>>()

        @Volatile
        var script: suspend (call: Int, onAudio: (FloatArray) -> Unit) -> Unit = { _, onAudio -> onAudio(FloatArray(100)) }

        private val voice = VieNeuTurboVoice(
            name = "Test",
            description = "",
            gender = "male",
            region = "",
            style = "",
            speakerEmbedding = FloatArray(1),
            refCodes = emptyList(),
            isUserVoice = false,
        )

        override fun isSupportedDevice(): Boolean = true

        override fun isModelReady(): Boolean = true

        override suspend fun loadVoices(): List<VieNeuTurboVoice> = listOf(voice)

        override suspend fun resolveVoice(voiceIdOrName: String?): VieNeuTurboVoice =
            voice.copy(name = voiceIdOrName.orEmpty())

        override suspend fun ensureLoaded(threads: Int) = Unit

        override suspend fun awaitPendingUnload() = Unit

        override suspend fun unload() = Unit

        override suspend fun prepareChunks(text: String, threads: Int, maxChars: Int): List<PreparedChunk> =
            listOf(PreparedChunk(text = text, phonemes = "ipa($text)", gapBefore = ChunkGap.FIRST))

        override suspend fun synthesizeChunk(
            phonemes: String,
            voice: VieNeuTurboVoice,
            params: VieNeuTurboParams,
            threads: Int,
            isCancelled: () -> Boolean,
            onAudio: (FloatArray) -> Unit,
        ): Int {
            val call = synthCount.incrementAndGet()
            synthesized += voice.name to phonemes
            script(call, onAudio)
            return 0
        }
    }

    private class FakePcmPlayer : VieNeuPcmPlayer(sampleRate = 48_000) {
        val writtenSizes = CopyOnWriteArrayList<Int>()
        private var framesWritten = 0L

        override fun ensureStarted(): Long = 1L

        override fun writeSamples(samples: FloatArray, expectedEpoch: Long, isCancelled: () -> Boolean): Long {
            if (isCancelled()) return -1L
            writtenSizes += samples.size
            framesWritten += samples.size
            return framesWritten
        }

        override fun writeSilence(sampleCount: Int, expectedEpoch: Long, isCancelled: () -> Boolean): Long {
            if (isCancelled()) return -1L
            framesWritten += sampleCount
            return framesWritten
        }

        override suspend fun awaitFramePlayed(targetFrame: Long, expectedEpoch: Long, isCancelled: () -> Boolean): Boolean =
            !isCancelled()

        override fun pauseAndFlush() = Unit

        override fun close() = Unit
    }

    @Before
    fun setUp() {
        testDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    }

    @After
    fun tearDown() {
        testDispatcher.close()
    }

    private fun readyWrapper(runtime: FakeTurboRuntime, player: FakePcmPlayer): VieNeuTurboTtsEngineWrapper {
        val wrapper = VieNeuTurboTtsEngineWrapper(runtime, player, testDispatcher, TestTtsMessages)
        val ready = CountDownLatch(1)
        wrapper.initialize(onReady = { ready.countDown() }, onError = {})
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        return wrapper
    }

    @Test
    fun `speak plays first prefetched piece before prefetch synthesis finishes`() {
        val release = CompletableDeferred<Unit>()
        val firstPieceEmitted = CountDownLatch(1)
        val runtime = FakeTurboRuntime().apply {
            script = { _, onAudio ->
                onAudio(FloatArray(100))
                firstPieceEmitted.countDown()
                release.await()
                onAudio(FloatArray(200))
            }
        }
        val player = FakePcmPlayer()
        val wrapper = readyWrapper(runtime, player)

        val chunk = TtsChunk(id = 5, paragraphIndex = 0, text = "Câu đang tổng hợp dở.")
        wrapper.prefetch(chunk)
        assertTrue(firstPieceEmitted.await(5, TimeUnit.SECONDS))

        val started = CountDownLatch(1)
        val done = CountDownLatch(1)
        var error: String? = null
        wrapper.speak(chunk, onChunkStart = { started.countDown() }, onChunkDone = { done.countDown() }, onError = { error = it })

        assertTrue("onChunkStart chưa gọi khi mảnh đầu đã có", started.await(5, TimeUnit.SECONDS))
        // onChunkStart được gọi ngay trước khi ghi mảnh đầu ở luồng khác, nên phải chờ lần ghi đó.
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (100 !in player.writtenSizes && System.nanoTime() < deadline) Thread.sleep(5)
        assertEquals(listOf(100), player.writtenSizes.filter { it == 100 || it == 200 })
        assertFalse(done.await(200, TimeUnit.MILLISECONDS))

        release.complete(Unit)
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertNull(error)
        assertEquals(listOf(100, 200), player.writtenSizes.filter { it == 100 || it == 200 })
        assertEquals(1, runtime.synthCount.get())
    }

    @Test
    fun `speak without prefetch synthesizes normally`() {
        val runtime = FakeTurboRuntime()
        val player = FakePcmPlayer()
        val wrapper = readyWrapper(runtime, player)

        val done = CountDownLatch(1)
        var startedId: Int? = null
        var error: String? = null
        wrapper.speak(
            TtsChunk(id = 8, paragraphIndex = 0, text = "Câu không prefetch."),
            onChunkStart = { startedId = it },
            onChunkDone = { done.countDown() },
            onError = { error = it },
        )

        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertNull(error)
        assertEquals(8, startedId)
        assertEquals(1, runtime.synthCount.get())
        assertTrue(player.writtenSizes.contains(100))
    }

    @Test
    fun `speak falls back to synthesis when prefetch fails before any piece`() {
        val runtime = FakeTurboRuntime().apply {
            script = { call, onAudio ->
                if (call == 1) throw IllegalStateException("Prefetch ONNX lỗi")
                onAudio(FloatArray(100))
            }
        }
        val player = FakePcmPlayer()
        val wrapper = readyWrapper(runtime, player)

        val chunk = TtsChunk(id = 9, paragraphIndex = 0, text = "Câu prefetch bị lỗi.")
        wrapper.prefetch(chunk)
        runBlocking(testDispatcher) {}

        val done = CountDownLatch(1)
        var error: String? = null
        wrapper.speak(chunk, onChunkStart = {}, onChunkDone = { done.countDown() }, onError = { error = it })

        assertTrue("Speak không hoàn tất sau prefetch lỗi", done.await(5, TimeUnit.SECONDS))
        assertNull(error)
        assertEquals(2, runtime.synthCount.get())
        assertTrue(player.writtenSizes.contains(100))
    }

    @Test
    fun `sentence with two parts is synthesized with each part voice in order`() {
        val runtime = FakeTurboRuntime()
        val wrapper = readyWrapper(runtime, FakePcmPlayer())
        val chunk = twoVoiceChunk("vieneu-turbo:other")

        wrapper.prefetch(chunk)
        runBlocking(testDispatcher) {}
        speakAndAwait(wrapper, chunk)

        assertEquals(
            listOf("vieneu-turbo:other" to "ipa(Đi.)", DEFAULT_VOICE to "ipa(Hắn nói.)"),
            runtime.synthesized.toList(),
        )
    }

    @Test
    fun `prefetch of the same text with different parts is not reused`() {
        val runtime = FakeTurboRuntime()
        val wrapper = readyWrapper(runtime, FakePcmPlayer())

        wrapper.prefetch(twoVoiceChunk("vieneu-turbo:other"))
        runBlocking(testDispatcher) {}
        runtime.synthesized.clear()
        speakAndAwait(wrapper, twoVoiceChunk("vieneu-turbo:third"))

        assertEquals(listOf("vieneu-turbo:third", DEFAULT_VOICE), runtime.synthesized.map { it.first })
    }

    private fun twoVoiceChunk(dialogueVoiceId: String) = TtsChunk(
        id = 1,
        paragraphIndex = 0,
        text = "Đi. Hắn nói.",
        parts = listOf(TtsSpeechPart("Đi.", dialogueVoiceId), TtsSpeechPart("Hắn nói.")),
    )

    private fun speakAndAwait(wrapper: VieNeuTurboTtsEngineWrapper, chunk: TtsChunk) {
        val done = CountDownLatch(1)
        wrapper.speak(chunk, onChunkStart = {}, onChunkDone = { done.countDown() })
        assertTrue(done.await(5, TimeUnit.SECONDS))
    }

    private companion object {
        val DEFAULT_VOICE = TtsVoiceCatalog.DEFAULT_VIENEU_TURBO_VOICE_ID
    }
}
