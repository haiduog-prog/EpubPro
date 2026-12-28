package com.epubpro.feature.profile.audio

import com.epubpro.core.designsystem.components.VoicePreview
import com.epubpro.core.reader.tts.TtsEngine
import com.epubpro.core.storage.TtsBubblePreferences
import com.epubpro.core.storage.TtsBubblePreferencesManager
import com.epubpro.core.storage.TtsPreferencesManager
import com.epubpro.core.tts.ChunkGap
import com.epubpro.core.tts.DownloadProgress
import com.epubpro.core.tts.PreparedChunk
import com.epubpro.core.tts.ResourceInventory
import com.epubpro.core.tts.SherpaTtsEngine
import com.epubpro.core.tts.TtsVoiceCatalog
import com.epubpro.core.tts.VieNeuDeviceSupportChecker
import com.epubpro.core.tts.VieNeuDownloadCoordinator
import com.epubpro.core.tts.VieNeuDownloadState
import com.epubpro.core.tts.VieNeuModelDownloader
import com.epubpro.core.tts.VieNeuNanoVoice
import com.epubpro.core.tts.VieNeuPcmPlayer
import com.epubpro.core.tts.VieNeuRuntimeManager
import com.epubpro.core.tts.VieNeuTurboModelDownloader
import com.epubpro.core.tts.VieNeuTurboParams
import com.epubpro.core.tts.VieNeuTurboRuntimeManager
import com.epubpro.core.tts.VieNeuTurboVoice
import com.epubpro.core.tts.VoiceCatalog
import com.epubpro.core.tts.VoiceModelDownloader
import com.epubpro.domain.model.AiTtsBackend
import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.model.TtsSettings
import com.epubpro.domain.model.TtsVoice
import com.epubpro.domain.model.VieNeuQualityPreset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.stub

@OptIn(ExperimentalCoroutinesApi::class)
class AudioSettingsViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var mainDispatcher: TestDispatcher

    private class FakeSupportChecker(
        var supported: Boolean = true,
    ) : VieNeuDeviceSupportChecker() {
        override fun isSupported(): Boolean = supported
    }

    private class FakeDownloadCoordinator(
        downloader: VieNeuModelDownloader,
        supportChecker: VieNeuDeviceSupportChecker,
        dispatcher: CoroutineDispatcher,
        initialReady: Boolean = false,
    ) : VieNeuDownloadCoordinator(downloader, supportChecker, dispatcher) {
        private val fakeState = MutableStateFlow(
            if (initialReady) {
                readyState(downloader)
            } else {
                idleState(downloader)
            },
        )

        var startCount = 0
        var cancelCount = 0
        var clearCount = 0

        override val state: StateFlow<VieNeuDownloadState>
            get() = fakeState.asStateFlow()

        fun emitState(newState: VieNeuDownloadState) {
            fakeState.value = newState
        }

        override fun startDownload(): Boolean {
            startCount++
            return true
        }

        override fun cancelDownload() {
            cancelCount++
        }

        override fun clearModel() {
            clearCount++
        }

        companion object {
            fun idleState(downloader: VieNeuModelDownloader): VieNeuDownloadState.Idle =
                VieNeuDownloadState.Idle(
                    ResourceInventory(
                        modelDir = downloader.modelDir,
                        presentCount = 0,
                        totalCount = VieNeuModelDownloader.REQUIRED_ARTIFACTS.size,
                        existingBytes = 0L,
                        missingBytes = VieNeuModelDownloader.TOTAL_EXPECTED_BYTES,
                    ),
                )

            fun readyState(downloader: VieNeuModelDownloader): VieNeuDownloadState.Ready =
                VieNeuDownloadState.Ready(
                    ResourceInventory(
                        modelDir = downloader.modelDir,
                        presentCount = VieNeuModelDownloader.REQUIRED_ARTIFACTS.size,
                        totalCount = VieNeuModelDownloader.REQUIRED_ARTIFACTS.size,
                        existingBytes = VieNeuModelDownloader.TOTAL_EXPECTED_BYTES,
                        missingBytes = 0L,
                    ),
                )
        }
    }

    private class FakeRuntimeManager(
        downloader: VieNeuModelDownloader,
        supportChecker: VieNeuDeviceSupportChecker,
        var ready: Boolean = false,
    ) : VieNeuRuntimeManager(
        assetsJsonProvider = { "{}" },
        downloader = downloader,
        deviceSupportChecker = supportChecker,
    ) {
        private val sampleVoice = VieNeuNanoVoice(
            name = "Minh Quân",
            description = "Nam · Bắc · Tự nhiên",
            gender = "male",
            speakerEmbedding = FloatArray(192) { 0.1f },
            style = Array(50) { FloatArray(256) { 0.01f } },
        )

        var unloadCount = 0
        var synthCalls = 0
        var lastSteps = -1
        var lastCfg = -1f
        var lastSway = 0f
        var lastThreads = -1
        var lastSpeed = -1f
        var synthFailure: Throwable? = null
        var beforeSynth: suspend () -> Unit = {}
        var synthGate: CompletableDeferred<Unit>? = null
        var chunksToPrepare: List<PreparedChunk>? = null

        override fun isSupportedDevice(): Boolean = super.isSupportedDevice()

        override fun isModelReady(): Boolean = ready

        override suspend fun loadVoiceCatalog(): VoiceCatalog =
            VoiceCatalog(defaultVoiceName = "Minh Quân", voices = listOf(sampleVoice))

        val resolvedVoices = mutableListOf<String?>()

        override suspend fun resolveVoice(voiceIdOrName: String?): VieNeuNanoVoice {
            resolvedVoices += voiceIdOrName
            return sampleVoice
        }

        override suspend fun prepareChunks(text: String, threads: Int, maxChars: Int): List<PreparedChunk> {
            return chunksToPrepare ?: listOf(
                PreparedChunk(text = text, phonemes = "s i n c h a o", gapBefore = ChunkGap.FIRST),
            )
        }

        override suspend fun synthesizeChunk(
            phonemes: String,
            voice: VieNeuNanoVoice,
            steps: Int,
            cfg: Float,
            sway: Float,
            speed: Float,
            threads: Int,
            seed: Long?,
            isCancelled: () -> Boolean,
        ): FloatArray {
            beforeSynth()
            synthFailure?.let { throw it }
            synthGate?.await()
            synthCalls++
            lastSteps = steps
            lastCfg = cfg
            lastSway = sway
            lastThreads = threads
            lastSpeed = speed
            return FloatArray(480) { 0.2f }
        }

        override suspend fun unload() {
            unloadCount++
        }
    }

    /**
     * Runtime VieNeu Turbo giả: chỉ điều khiển trạng thái "model đã tải" để kiểm tra luật persist cài đặt.
     */
    private class FakeTurboRuntimeManager(
        downloader: VieNeuTurboModelDownloader,
        supportChecker: VieNeuDeviceSupportChecker,
        nanoRuntime: VieNeuRuntimeManager,
        var ready: Boolean,
    ) : VieNeuTurboRuntimeManager(
        officialVoicesJson = { "{}" },
        userVoicesJson = { null },
        downloader = downloader,
        deviceSupportChecker = supportChecker,
        nanoRuntime = nanoRuntime,
    ) {
        var synthFailure: Throwable? = null
        var synthGate: CompletableDeferred<Unit>? = null
        var onResolveVoice: () -> Unit = {}
        var beforeSynth: suspend () -> Unit = {}

        override fun isModelReady(): Boolean = ready

        override suspend fun unload() = Unit

        override suspend fun resolveVoice(voiceIdOrName: String?): VieNeuTurboVoice {
            onResolveVoice()
            return VieNeuTurboVoice(voiceIdOrName.orEmpty(), "", "", "", "", FloatArray(1), emptyList(), false)
        }

        override suspend fun prepareChunks(text: String, threads: Int, maxChars: Int): List<PreparedChunk> =
            listOf(PreparedChunk(text = text, phonemes = "s i n", gapBefore = ChunkGap.FIRST))

        override suspend fun synthesizeChunk(
            phonemes: String,
            voice: VieNeuTurboVoice,
            params: VieNeuTurboParams,
            threads: Int,
            isCancelled: () -> Boolean,
            onAudio: (FloatArray) -> Unit,
        ): Int {
            beforeSynth()
            synthGate?.await()
            synthFailure?.let { throw it }
            onAudio(FloatArray(480) { 0.2f })
            return 480
        }
    }

    private class FakePcmPlayer : VieNeuPcmPlayer() {
        var playedSamples: FloatArray? = null
        var pauseAndFlushCount = 0
        var playGate: CompletableDeferred<Unit>? = null
        var openCount = 0
        var onOpening: () -> Unit = {}

        /** Track đang mở, tức còn giữ audio focus. */
        var isOpen = false

        override fun ensureStarted(): Long {
            onOpening()
            openCount++
            isOpen = true
            return 1L
        }

        override fun writeSamples(samples: FloatArray, expectedEpoch: Long, isCancelled: () -> Boolean): Long =
            samples.size.toLong()

        override suspend fun awaitFramePlayed(
            targetFrame: Long,
            expectedEpoch: Long,
            isCancelled: () -> Boolean,
        ): Boolean {
            playGate?.await()
            return true
        }

        override suspend fun playOneShot(samples: FloatArray, isCancelled: () -> Boolean) {
            playedSamples = samples
            playGate?.await()
        }

        override fun pauseAndFlush() {
            pauseAndFlushCount++
            isOpen = false
        }

        override fun close() = Unit
    }

    private class FakeNativeTtsEngine : TtsEngine {
        var onReady: (() -> Unit)? = null
        var onError: ((String) -> Unit)? = null

        /**
         * Giữ lại hai callback để test tự quyết định bộ đọc hệ thống sẵn sàng hay lỗi.
         */
        override fun initialize(onReady: () -> Unit, onError: (String) -> Unit) {
            this.onReady = onReady
            this.onError = onError
        }
        override fun speak(
            chunk: TtsChunk,
            onChunkStart: (Int) -> Unit,
            onChunkDone: (Int) -> Unit,
            onError: (String) -> Unit,
        ) = Unit
        override fun pause() = Unit
        override fun resume() = Unit
        override fun stop() = Unit
        override fun setLanguage(language: String) = Unit
        override fun setSpeed(speed: Float) = Unit
        override fun setPitch(pitch: Float) = Unit
        override fun setGain(gain: Float) = Unit
        override fun setVoice(voiceId: String?) = Unit
        override fun getAvailableVoices(language: String): List<TtsVoice> = emptyList()
        override fun shutdown() = Unit
    }

    private data class TestHarness(
        val viewModel: AudioSettingsViewModel,
        val settingsFlow: MutableStateFlow<TtsSettings>,
        val downloader: VieNeuModelDownloader,
        val coordinator: FakeDownloadCoordinator,
        val runtimeManager: FakeRuntimeManager,
        val pcmPlayer: FakePcmPlayer,
        val downloadedSherpaIds: MutableSet<String>,
        val nativeEngine: FakeNativeTtsEngine,
        val sherpaEngine: SherpaTtsEngine,
        val turboRuntime: FakeTurboRuntimeManager?,
        val turboPlayer: FakePcmPlayer?,
    )

    @Before
    fun setUp() {
        mainDispatcher = StandardTestDispatcher()
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun buildHarness(
        initialSettings: TtsSettings = TtsSettings(),
        isVieNeuSupported: Boolean = true,
        isVieNeuReady: Boolean = false,
        initialSherpaDownloaded: Set<String> = emptySet(),
        withTurbo: Boolean = false,
        isTurboReady: Boolean = false,
        previewDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    ): TestHarness {
        val modelDir = tempFolder.newFolder()
        val downloader = VieNeuModelDownloader { modelDir }
        val supportChecker = FakeSupportChecker(isVieNeuSupported)
        val coordinator = FakeDownloadCoordinator(
            downloader = downloader,
            supportChecker = supportChecker,
            dispatcher = mainDispatcher,
            initialReady = isVieNeuReady,
        )
        val runtimeManager = FakeRuntimeManager(
            downloader = downloader,
            supportChecker = supportChecker,
            ready = isVieNeuReady,
        )
        val settingsFlow = MutableStateFlow(initialSettings)
        val preferencesManager: TtsPreferencesManager = mock {
            on { this.settingsFlow } doReturn settingsFlow
            on { getSettings() } doAnswer { settingsFlow.value }
            on { saveSettings(any()) } doAnswer { invocation ->
                settingsFlow.value = invocation.getArgument(0)
                Unit
            }
        }
        val bubbleFlow = MutableStateFlow(TtsBubblePreferences())
        val bubblePreferencesManager: TtsBubblePreferencesManager = mock {
            on { preferencesFlow } doReturn bubbleFlow
            on { getPreferences() } doAnswer { bubbleFlow.value }
        }
        val downloadedSherpaIds = initialSherpaDownloaded.toMutableSet()
        val voiceModelDownloader: VoiceModelDownloader = mock {
            on { isModelDownloaded(any()) } doAnswer { invocation ->
                downloadedSherpaIds.contains(invocation.getArgument(0))
            }
            on { isEspeakDataReady() } doReturn true
            on { getModelPath(any()) } doReturn "model.onnx"
            on { getTokensPath(any()) } doReturn "tokens.txt"
            on { getEspeakDataDir() } doReturn "espeak"
        }
        val sherpaEngine: SherpaTtsEngine = mock()
        val pcmPlayer = FakePcmPlayer()
        val turboDownloader = VieNeuTurboModelDownloader(
            modelDirProvider = { tempFolder.root.resolve("vieneu-turbo") },
            nanoDirProvider = { modelDir },
        )
        val turboCoordinator = if (withTurbo) {
            FakeDownloadCoordinator(turboDownloader, supportChecker, mainDispatcher, initialReady = isTurboReady)
        } else {
            null
        }
        val turboRuntime = if (withTurbo) {
            FakeTurboRuntimeManager(turboDownloader, supportChecker, runtimeManager, ready = isTurboReady)
        } else {
            null
        }

        val turboPlayer = if (withTurbo) FakePcmPlayer() else null
        val nativeEngine = FakeNativeTtsEngine()
        val viewModel = AudioSettingsViewModel(
            previewAudioDispatcher = previewDispatcher,
            voiceModelDownloader = voiceModelDownloader,
            ttsEngine = sherpaEngine,
            preferencesManager = preferencesManager,
            bubblePreferencesManager = bubblePreferencesManager,
            vieNeuDownloadCoordinator = coordinator,
            vieNeuRuntimeManager = runtimeManager,
            vieNeuDeviceSupportChecker = supportChecker,
            nativeTtsEngineFactory = { nativeEngine },
            vieNeuPcmPlayer = pcmPlayer,
            resolveString = { resId, args ->
                if (args.isEmpty()) "res:$resId" else "res:$resId:${args.joinToString(",")}"
            },
            vieNeuTurboDownloadCoordinator = turboCoordinator,
            vieNeuTurboRuntimeManager = turboRuntime,
            vieNeuTurboPcmPlayer = turboPlayer,
        )
        return TestHarness(
            viewModel = viewModel,
            settingsFlow = settingsFlow,
            downloader = downloader,
            coordinator = coordinator,
            runtimeManager = runtimeManager,
            pcmPlayer = pcmPlayer,
            downloadedSherpaIds = downloadedSherpaIds,
            nativeEngine = nativeEngine,
            sherpaEngine = sherpaEngine,
            turboRuntime = turboRuntime,
            turboPlayer = turboPlayer,
        )
    }

    /**
     * Bộ đọc hệ thống lỗi thì báo ở trạng thái riêng, không lẫn vào lỗi tải giọng AI; sẵn sàng lại thì hết báo.
     */
    @Test
    fun `system TTS init failure is reported separately and cleared once ready`() = runTest {
        val harness = buildHarness(initialSettings = TtsSettings(isAiVoice = false))
        advanceUntilIdle()
        assertFalse(harness.viewModel.uiState.value.isSystemTtsUnavailable)

        harness.nativeEngine.onError?.invoke("init failed")
        val failed = harness.viewModel.uiState.value
        assertTrue(failed.isSystemTtsUnavailable)
        assertFalse(failed.isSystemTtsReady)
        assertNull(failed.downloadError)

        harness.nativeEngine.onReady?.invoke()
        val ready = harness.viewModel.uiState.value
        assertFalse(ready.isSystemTtsUnavailable)
        assertTrue(ready.isSystemTtsReady)
    }

    @Test
    fun `dialogue voices and emotion are persisted and restored`() = runTest {
        val narrator = TtsSettings(isAiVoice = true, voiceId = "vieneu:Minh Quân")
        val harness = buildHarness(initialSettings = narrator, isVieNeuReady = true)
        advanceUntilIdle()
        val voices = harness.viewModel.uiState.value.filteredAiVoices

        harness.viewModel.onDialogueVoiceSelected(voices[1].id)
        harness.viewModel.onFemaleDialogueVoiceSelected(voices[2].id)
        harness.viewModel.onReadsWithEmotionChanged(true)
        advanceUntilIdle()

        val saved = harness.settingsFlow.value
        assertEquals(voices[1].id, saved.dialogueVoiceId)
        assertEquals(voices[2].id, saved.femaleDialogueVoiceId)
        assertTrue(saved.readsWithEmotion)

        val reopened = buildHarness(initialSettings = saved, isVieNeuReady = true)
        advanceUntilIdle()
        val state = reopened.viewModel.uiState.value
        assertEquals(voices[1].id, state.dialogueVoiceId)
        assertEquals(voices[2].id, state.femaleDialogueVoiceId)
        assertTrue(state.readsWithEmotion)
    }

    @Test
    fun `selecting Turbo before its package is downloaded does not persist a Turbo voice`() = runTest {
        val harness = buildHarness(initialSettings = TtsSettings(isAiVoice = false), withTurbo = true, isTurboReady = false)
        advanceUntilIdle()

        harness.viewModel.onAiBackendSelected(AiTtsBackend.VIENEU_TURBO)
        advanceUntilIdle()

        val state = harness.viewModel.uiState.value
        assertTrue(state.isVieNeuTurboAvailable)
        assertEquals(AiTtsBackend.VIENEU_TURBO, state.selectedAiBackend)
        assertEquals(TtsVoiceCatalog.DEFAULT_VIENEU_TURBO_VOICE_ID, state.selectedVoiceId)
        assertFalse(harness.settingsFlow.value.isAiVoice)
        assertFalse(TtsSettings.isVieNeuTurboVoiceId(harness.settingsFlow.value.voiceId))
    }

    @Test
    fun `selecting a Turbo voice after download persists it with the Turbo prefix`() = runTest {
        val harness = buildHarness(initialSettings = TtsSettings(isAiVoice = false), withTurbo = true, isTurboReady = true)
        advanceUntilIdle()

        harness.viewModel.onAiBackendSelected(AiTtsBackend.VIENEU_TURBO)
        advanceUntilIdle()
        val userVoiceId = TtsVoiceCatalog.vieNeuTurboVoices.first().id
        harness.viewModel.onVoiceSelected(userVoiceId)
        advanceUntilIdle()

        assertTrue(harness.settingsFlow.value.isAiVoice)
        assertEquals(userVoiceId, harness.settingsFlow.value.voiceId)
        assertTrue(userVoiceId.startsWith(TtsSettings.VIENEU_TURBO_VOICE_ID_PREFIX))
        assertEquals(AiTtsBackend.VIENEU_TURBO, harness.viewModel.uiState.value.selectedAiBackend)
        assertTrue(harness.viewModel.uiState.value.filteredAiVoices.all { it.backend == AiTtsBackend.VIENEU_TURBO && it.isDownloaded })
    }

    @Test
    fun `init preserves stored VieNeu voice and config on supported arm64 device`() = runTest {
        val stored = TtsSettings(
            isConfigured = true,
            isAiVoice = true,
            language = "vi",
            voiceId = "vieneu:Minh Quân",
            speed = 1.2f,
            vieNeuPreset = VieNeuQualityPreset.CUSTOM,
            vieNeuSteps = 12,
            vieNeuCfg = 2.5f,
            vieNeuSway = -0.4f,
            vieNeuThreads = 2,
        )
        val harness = buildHarness(initialSettings = stored, isVieNeuSupported = true, isVieNeuReady = true)
        advanceUntilIdle()

        val state = harness.viewModel.uiState.value
        assertTrue(state.isAiVoice)
        assertTrue(state.isVieNeuSupported)
        assertTrue(state.isVieNeuModelReady)
        assertEquals(AiTtsBackend.VIENEU_NANO, state.selectedAiBackend)
        assertEquals("vieneu:Minh Quân", state.selectedVoiceId)
        assertEquals(VieNeuQualityPreset.CUSTOM, state.vieNeuPreset)
        assertEquals(12, state.vieNeuSteps)
        assertEquals(2.5f, state.vieNeuCfg, 0.001f)
        assertEquals(-0.4f, state.vieNeuSway, 0.001f)
        assertEquals(2, state.vieNeuThreads)
        assertEquals(1.2f, state.speechSpeed, 0.001f)
    }

    @Test
    fun `init falls back when stored VieNeu voice runs on unsupported 32bit device`() = runTest {
        val stored = TtsSettings(
            isConfigured = true,
            isAiVoice = true,
            language = "vi",
            voiceId = "vieneu:Minh Quân",
        )
        val harness = buildHarness(initialSettings = stored, isVieNeuSupported = false)
        advanceUntilIdle()

        val state = harness.viewModel.uiState.value
        assertFalse(state.isVieNeuSupported)
        assertFalse(state.isAiVoice)
        assertEquals(AiTtsBackend.SHERPA_VITS, state.selectedAiBackend)
        assertNull(state.selectedVoiceId)
        assertFalse(harness.settingsFlow.value.isAiVoice)
        assertNull(harness.settingsFlow.value.voiceId)
    }

    @Test
    fun `switching between VieNeu and Sherpa backends updates voice list and persists selection`() = runTest {
        val sherpaId = TtsVoiceCatalog.aiVoices.first().id
        val harness = buildHarness(
            initialSettings = TtsSettings(isAiVoice = false),
            isVieNeuSupported = true,
            isVieNeuReady = true,
            initialSherpaDownloaded = setOf(sherpaId),
        )
        advanceUntilIdle()

        harness.viewModel.onAiVoiceToggled(true)
        advanceUntilIdle()
        assertEquals(AiTtsBackend.VIENEU_NANO, harness.viewModel.uiState.value.selectedAiBackend)
        assertEquals(TtsVoiceCatalog.DEFAULT_VIENEU_VOICE_ID, harness.viewModel.uiState.value.selectedVoiceId)
        assertEquals(TtsVoiceCatalog.DEFAULT_VIENEU_VOICE_ID, harness.settingsFlow.value.voiceId)

        harness.viewModel.onAiBackendSelected(AiTtsBackend.SHERPA_VITS)
        advanceUntilIdle()
        assertEquals(AiTtsBackend.SHERPA_VITS, harness.viewModel.uiState.value.selectedAiBackend)
        assertEquals(sherpaId, harness.viewModel.uiState.value.selectedVoiceId)
        assertEquals(sherpaId, harness.settingsFlow.value.voiceId)
        assertTrue(harness.viewModel.uiState.value.filteredAiVoices.all { it.backend == AiTtsBackend.SHERPA_VITS })

        harness.viewModel.onAiBackendSelected(AiTtsBackend.VIENEU_NANO)
        advanceUntilIdle()
        assertEquals(AiTtsBackend.VIENEU_NANO, harness.viewModel.uiState.value.selectedAiBackend)
        assertEquals(TtsVoiceCatalog.DEFAULT_VIENEU_VOICE_ID, harness.viewModel.uiState.value.selectedVoiceId)
        assertTrue(harness.viewModel.uiState.value.filteredAiVoices.all { it.backend == AiTtsBackend.VIENEU_NANO })
    }

    @Test
    fun `unloaded VieNeu selection stays as UI draft until package download completes`() = runTest {
        val harness = buildHarness(
            initialSettings = TtsSettings(isAiVoice = false, voiceId = null),
            isVieNeuSupported = true,
            isVieNeuReady = false,
        )
        advanceUntilIdle()

        harness.viewModel.onAiVoiceToggled(true)
        advanceUntilIdle()

        assertTrue(harness.viewModel.uiState.value.isAiVoice)
        assertEquals(TtsVoiceCatalog.DEFAULT_VIENEU_VOICE_ID, harness.viewModel.uiState.value.selectedVoiceId)
        assertFalse(harness.settingsFlow.value.isAiVoice)
        assertNull(harness.settingsFlow.value.voiceId)

        harness.runtimeManager.ready = true
        harness.coordinator.emitState(FakeDownloadCoordinator.readyState(harness.downloader))
        advanceUntilIdle()

        assertTrue(harness.settingsFlow.value.isAiVoice)
        assertEquals(TtsVoiceCatalog.DEFAULT_VIENEU_VOICE_ID, harness.settingsFlow.value.voiceId)
    }

    @Test
    fun `download cancel and clear package actions delegate and sync state`() = runTest {
        val harness = buildHarness(isVieNeuSupported = true, isVieNeuReady = false)
        advanceUntilIdle()

        harness.viewModel.downloadVieNeuPackage()
        assertEquals(1, harness.coordinator.startCount)

        harness.coordinator.emitState(
            VieNeuDownloadState.Downloading(
                DownloadProgress(
                    currentFile = "vector_estimator.onnx",
                    fileIndex = 6,
                    totalFiles = 7,
                    downloadedBytes = 180_000_000L,
                    totalBytes = 360_000_000L,
                ),
            ),
        )
        advanceUntilIdle()
        var state = harness.viewModel.uiState.value
        assertTrue(state.isVieNeuDownloading)
        assertEquals("vector_estimator.onnx", state.vieNeuCurrentFile)
        assertEquals(180, state.vieNeuDownloadedMb)
        assertEquals(0.5f, state.vieNeuDownloadProgress, 0.001f)

        harness.runtimeManager.ready = true
        harness.coordinator.emitState(FakeDownloadCoordinator.readyState(harness.downloader))
        harness.viewModel.onAiVoiceToggled(true)
        advanceUntilIdle()
        state = harness.viewModel.uiState.value
        assertFalse(state.isVieNeuDownloading)
        assertTrue(state.isVieNeuModelReady)
        assertTrue(state.isModelDownloaded)
        assertTrue(state.filteredAiVoices.all { it.isDownloaded })

        harness.viewModel.cancelVieNeuDownload()
        assertEquals(1, harness.coordinator.cancelCount)

        harness.runtimeManager.ready = false
        harness.viewModel.clearVieNeuModel()
        harness.coordinator.emitState(FakeDownloadCoordinator.idleState(harness.downloader))
        advanceUntilIdle()
        assertEquals(1, harness.coordinator.clearCount)
        assertEquals(1, harness.runtimeManager.unloadCount)
        assertFalse(harness.viewModel.uiState.value.isVieNeuModelReady)
    }

    @Test
    fun `presets and tuning sliders auto-switch to CUSTOM and reset restores FAST defaults`() = runTest {
        val harness = buildHarness(isVieNeuSupported = true, isVieNeuReady = true)
        advanceUntilIdle()

        harness.viewModel.onVieNeuPresetSelected(VieNeuQualityPreset.BALANCED)
        advanceUntilIdle()
        var state = harness.viewModel.uiState.value
        assertEquals(VieNeuQualityPreset.BALANCED, state.vieNeuPreset)
        assertEquals(16, state.vieNeuSteps)
        assertEquals(3.0f, state.vieNeuCfg, 0.001f)
        assertEquals(0.0f, state.vieNeuSway, 0.001f)

        harness.viewModel.onVieNeuStepsChanged(11)
        assertEquals(VieNeuQualityPreset.CUSTOM, harness.viewModel.uiState.value.vieNeuPreset)
        assertEquals(11, harness.viewModel.uiState.value.vieNeuSteps)

        harness.viewModel.onVieNeuCfgChanged(2.44f)
        assertEquals(2.4f, harness.viewModel.uiState.value.vieNeuCfg, 0.001f)
        assertEquals(VieNeuQualityPreset.CUSTOM, harness.viewModel.uiState.value.vieNeuPreset)

        harness.viewModel.onVieNeuSwayChanged(-0.34f)
        assertEquals(-0.3f, harness.viewModel.uiState.value.vieNeuSway, 0.001f)

        harness.viewModel.onVieNeuThreadsSelected(2)
        assertEquals(2, harness.viewModel.uiState.value.vieNeuThreads)

        harness.viewModel.resetVieNeuDefaults()
        advanceUntilIdle()
        state = harness.viewModel.uiState.value
        assertEquals(VieNeuQualityPreset.FAST, state.vieNeuPreset)
        assertEquals(TtsSettings.DEFAULT_VIENEU_STEPS, state.vieNeuSteps)
        assertEquals(TtsSettings.DEFAULT_VIENEU_CFG, state.vieNeuCfg, 0.001f)
        assertEquals(TtsSettings.DEFAULT_VIENEU_SWAY, state.vieNeuSway, 0.001f)
        assertEquals(TtsSettings.DEFAULT_VIENEU_THREADS, state.vieNeuThreads)
        assertEquals(VieNeuQualityPreset.FAST, harness.settingsFlow.value.vieNeuPreset)
    }

    @Test
    fun `testVoice synthesizes VieNeu chunks with current config and supports stopActivePreview`() = runTest {
        val harness = buildHarness(
            initialSettings = TtsSettings(
                isConfigured = true,
                isAiVoice = true,
                language = "vi",
                voiceId = "vieneu:Minh Quân",
                speed = 1.15f,
                vieNeuPreset = VieNeuQualityPreset.CUSTOM,
                vieNeuSteps = 10,
                vieNeuCfg = 2.8f,
                vieNeuSway = -0.6f,
                vieNeuThreads = 2,
            ),
            isVieNeuSupported = true,
            isVieNeuReady = true,
        )
        harness.runtimeManager.chunksToPrepare = listOf(
            PreparedChunk(text = "Câu một.", phonemes = "k a u 1", gapBefore = ChunkGap.FIRST),
            PreparedChunk(text = "Câu hai.", phonemes = "k a u 2", gapBefore = ChunkGap.SENTENCE),
        )
        val gate = CompletableDeferred<Unit>()
        harness.pcmPlayer.playGate = gate
        advanceUntilIdle()

        harness.viewModel.testVoice("Câu một. Câu hai.")
        runCurrent()

        assertTrue(harness.viewModel.uiState.value.isPlaying)
        assertEquals(2, harness.runtimeManager.synthCalls)
        assertEquals(10, harness.runtimeManager.lastSteps)
        assertEquals(2.8f, harness.runtimeManager.lastCfg, 0.001f)
        assertEquals(-0.6f, harness.runtimeManager.lastSway, 0.001f)
        assertEquals(2, harness.runtimeManager.lastThreads)
        assertEquals(1.15f, harness.runtimeManager.lastSpeed, 0.001f)
        assertTrue((harness.pcmPlayer.playedSamples?.size ?: 0) > 960)

        harness.viewModel.stopActivePreview()
        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(harness.viewModel.uiState.value.isPlaying)
        assertTrue(harness.pcmPlayer.pauseAndFlushCount >= 1)
    }

    @Test
    fun `testVoice surfaces error message and resets isPlaying on VieNeu synthesis failure`() = runTest {
        val harness = buildHarness(
            initialSettings = TtsSettings(
                isConfigured = true,
                isAiVoice = true,
                language = "vi",
                voiceId = "vieneu:Minh Quân",
            ),
            isVieNeuSupported = true,
            isVieNeuReady = true,
        )
        harness.runtimeManager.synthFailure = IllegalStateException("onnx-boom")
        advanceUntilIdle()

        harness.viewModel.testVoice("Thử lỗi tổng hợp.")
        advanceUntilIdle()

        val state = harness.viewModel.uiState.value
        assertFalse(state.isPlaying)
        assertTrue(state.vieNeuDownloadError?.contains("onnx-boom") == true)
    }

    /** Nghe thử giọng trong danh sách không lưu lựa chọn, đọc đúng giọng đó, báo đang tải rồi đang phát. */
    @Test
    fun `dialogue voice preview plays the tapped voice without saving it`() = runTest {
        val (harness, voices) = readyNanoHarness()
        val gate = CompletableDeferred<Unit>()
        harness.pcmPlayer.playGate = gate
        val synthesis = CompletableDeferred<Unit>()
        harness.runtimeManager.synthGate = synthesis

        harness.viewModel.toggleDialogueVoicePreview(VoicePreview.DIALOGUE, voices[1])
        assertEquals(VoicePreview(VoicePreview.DIALOGUE, voices[1]), harness.viewModel.uiState.value.dialoguePreview)
        synthesis.complete(Unit)
        runCurrent()

        assertEquals(listOf(voices[1]), harness.runtimeManager.resolvedVoices)
        assertEquals(1.3f, harness.runtimeManager.lastSpeed, 0.001f)
        assertEquals(false, harness.viewModel.uiState.value.dialoguePreview?.isLoading)
        assertEquals(null, harness.settingsFlow.value.dialogueVoiceId)

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(null, harness.viewModel.uiState.value.dialoguePreview)
        assertFalse(harness.viewModel.uiState.value.isPlaying)
    }

    /** Bấm giọng khác thì giọng cũ dừng và không xóa trạng thái của giọng mới; bấm lại đúng giọng thì dừng. */
    @Test
    fun `previewing another dialogue voice replaces the first and tapping again stops`() = runTest {
        val (harness, voices) = readyNanoHarness()
        harness.pcmPlayer.playGate = CompletableDeferred()

        harness.viewModel.toggleDialogueVoicePreview(VoicePreview.DIALOGUE, voices[1])
        runCurrent()
        val flushes = harness.pcmPlayer.pauseAndFlushCount
        harness.viewModel.toggleDialogueVoicePreview(VoicePreview.DIALOGUE, voices[2])
        runCurrent()

        assertTrue(harness.pcmPlayer.pauseAndFlushCount > flushes)
        assertEquals(voices[2], harness.viewModel.uiState.value.dialoguePreview?.voiceId)

        harness.viewModel.toggleDialogueVoicePreview(VoicePreview.DIALOGUE, voices[2])
        runCurrent()
        assertEquals(null, harness.viewModel.uiState.value.dialoguePreview)
        assertFalse(harness.viewModel.uiState.value.isPlaying)
    }

    /** Lời thoại nữ chưa chọn giọng thì nghe bằng giọng lời thoại, như khi nghe sách. */
    @Test
    fun `female dialogue preview falls back to the dialogue voice`() = runTest {
        val (harness, voices) = readyNanoHarness()
        harness.viewModel.onDialogueVoiceSelected(voices[1])

        harness.viewModel.toggleDialogueVoicePreview(VoicePreview.FEMALE_DIALOGUE, null)
        advanceUntilIdle()

        assertEquals(listOf(voices[1]), harness.runtimeManager.resolvedVoices)
    }

    /**
     * Màn cài đặt đang dùng giọng Nano đã tải, tốc độ 1.3.
     *
     * @return Bộ test và mã các giọng Nano.
     */
    private fun TestScope.readyNanoHarness(): Pair<TestHarness, List<String>> {
        val voices = TtsVoiceCatalog.vieNeuVoices.map { it.id }
        val harness = buildHarness(
            initialSettings = TtsSettings(isConfigured = true, isAiVoice = true, voiceId = voices[0], speed = 1.3f),
            isVieNeuReady = true,
        )
        advanceUntilIdle()
        return harness to voices
    }

    /** Nano: đổi giọng người dẫn khi giọng nghe thử còn đang tải thì nút phải về rảnh. */
    @Test
    fun `changing the narrator while a nano preview loads clears it`() = runTest {
        val (harness, voices) = readyNanoHarness()
        harness.runtimeManager.synthGate = CompletableDeferred()
        assertNarratorChangeClearsPreview(harness, voices, isLoading = true)
    }

    /** Nano: đổi giọng người dẫn khi giọng nghe thử đang phát thì nút phải về rảnh. */
    @Test
    fun `changing the narrator while a nano preview plays clears it`() = runTest {
        val (harness, voices) = readyNanoHarness()
        harness.pcmPlayer.playGate = CompletableDeferred()
        assertNarratorChangeClearsPreview(harness, voices, isLoading = false)
    }

    /** Turbo: đổi giọng người dẫn khi giọng nghe thử còn đang tải thì nút phải về rảnh. */
    @Test
    fun `changing the narrator while a turbo preview loads clears it`() = runTest {
        val (harness, voices) = readyTurboHarness()
        harness.turboRuntime!!.synthGate = CompletableDeferred()
        assertNarratorChangeClearsPreview(harness, voices, isLoading = true)
        assertFalse(harness.turboPlayer!!.isOpen)
    }

    /** Turbo: đổi giọng người dẫn khi giọng nghe thử đang phát thì nút phải về rảnh. */
    @Test
    fun `changing the narrator while a turbo preview plays clears it`() = runTest {
        val (harness, voices) = readyTurboHarness()
        harness.turboPlayer!!.playGate = CompletableDeferred()
        assertNarratorChangeClearsPreview(harness, voices, isLoading = false)
        assertFalse(harness.turboPlayer.isOpen)
    }

    /**
     * Nghe thử một giọng lời thoại rồi đổi giọng người dẫn: giọng mới được chọn, không còn gì đang nghe thử.
     *
     * @param harness Bộ test có engine đang chờ ở lúc tải hoặc lúc phát.
     * @param voices Mã các giọng.
     * @param isLoading `true` khi engine đang chờ ở lúc tải.
     */
    private fun TestScope.assertNarratorChangeClearsPreview(
        harness: TestHarness,
        voices: List<String>,
        isLoading: Boolean,
    ) {
        val viewModel = harness.viewModel
        viewModel.toggleDialogueVoicePreview(VoicePreview.DIALOGUE, voices[1])
        runCurrent()
        assertEquals(
            VoicePreview(VoicePreview.DIALOGUE, voices[1], isLoading),
            viewModel.uiState.value.dialoguePreview,
        )

        viewModel.onVoiceSelected(voices[2])
        runCurrent()

        assertEquals(voices[2], viewModel.uiState.value.selectedVoiceId)
        assertNull(viewModel.uiState.value.dialoguePreview)
        assertFalse(viewModel.uiState.value.isPlaying)
    }

    /** Sherpa: lần nghe cũ lỗi muộn sau khi lần mới đã bắt đầu thì không hiện lỗi và không tắt trạng thái lần mới. */
    @Test
    fun `late sherpa failure of a replaced preview is dropped`() = runTest {
        val sherpaId = TtsVoiceCatalog.aiVoices.first().id
        val harness = buildHarness(
            initialSettings = TtsSettings(isConfigured = true, isAiVoice = true, voiceId = sherpaId),
            initialSherpaDownloaded = setOf(sherpaId),
        )
        advanceUntilIdle()
        val slow = CompletableDeferred<Unit>()
        var calls = 0
        harness.sherpaEngine.stub {
            onBlocking { speak(any(), any(), any()) } doSuspendableAnswer {
                if (calls++ == 0) withContext(NonCancellable) { slow.await() } else CompletableDeferred<Unit>().await()
            }
        }

        harness.viewModel.testVoice("một")
        runCurrent()
        harness.viewModel.testVoice("hai")
        runCurrent()
        slow.completeExceptionally(IllegalStateException("late"))
        runCurrent()

        assertEquals(2, calls)
        assertNull(harness.viewModel.uiState.value.downloadError)
        assertTrue(harness.viewModel.uiState.value.isPlaying)

        harness.viewModel.stopActivePreview()
        runCurrent()
        assertFalse(harness.viewModel.uiState.value.isPlaying)
    }

    /** Turbo lỗi sau khi đã mở track thì phải đóng track, nếu không sách đang nghe kẹt tạm dừng. */
    @Test
    fun `turbo failure after opening the track releases it`() = runTest {
        val (harness, voices) = readyTurboHarness()
        harness.turboRuntime!!.synthFailure = IllegalStateException("turbo-boom")

        harness.viewModel.toggleDialogueVoicePreview(VoicePreview.DIALOGUE, voices[1])
        advanceUntilIdle()

        val state = harness.viewModel.uiState.value
        assertEquals(1, harness.turboPlayer!!.openCount)
        assertFalse(harness.turboPlayer.isOpen)
        assertFalse(state.isPlaying)
        assertNull(state.dialoguePreview)
        assertTrue(state.vieNeuTurboDownloadError?.contains("turbo-boom") == true)
    }

    /** Bấm dừng lúc còn nạp giọng thì không mở track, nên không lấy audio focus của sách. */
    @Test
    fun `stopping turbo before the track opens never opens it`() = runTest {
        val (harness, voices) = readyTurboHarness(mainDispatcher)
        harness.turboRuntime!!.onResolveVoice = { harness.viewModel.stopActivePreview() }

        harness.viewModel.toggleDialogueVoicePreview(VoicePreview.DIALOGUE, voices[1])
        advanceUntilIdle()

        assertEquals(0, harness.turboPlayer!!.openCount)
        assertFalse(harness.viewModel.uiState.value.isPlaying)
    }

    /** Bấm dừng đúng lúc track đang mở: lệnh dừng chạy trước khi có track, nên lần nghe thử phải tự đóng. */
    @Test
    fun `stopping turbo while the track is opening still releases it`() = runTest {
        val (harness, voices) = readyTurboHarness(mainDispatcher)
        harness.turboPlayer!!.onOpening = { harness.viewModel.stopActivePreview() }

        harness.viewModel.toggleDialogueVoicePreview(VoicePreview.DIALOGUE, voices[1])
        advanceUntilIdle()

        assertEquals(1, harness.turboPlayer.openCount)
        assertFalse(harness.turboPlayer.isOpen)
        assertFalse(harness.viewModel.uiState.value.isPlaying)
    }

    /** Nano: báo có tiếng của giọng A tới sau khi đã bấm giọng B thì không đổi trạng thái của B. */
    @Test
    fun `late nano start of the first voice leaves the second loading`() = runTest {
        val (harness, voices) = readyNanoHarness()
        val first = CompletableDeferred<Unit>()
        harness.runtimeManager.synthGate = first
        harness.pcmPlayer.playGate = CompletableDeferred()

        assertLateFirstVoiceIsIgnored(harness, voices, first) { harness.runtimeManager.synthGate = it }
    }

    /** Nano: lỗi của giọng A tới sau khi đã bấm giọng B thì không hiện và không xóa trạng thái của B. */
    @Test
    fun `late nano failure of the first voice leaves the second loading`() = runTest {
        val (harness, voices) = readyNanoHarness()
        val first = CompletableDeferred<Unit>()
        harness.runtimeManager.synthGate = first

        assertLateFirstVoiceIsIgnored(harness, voices, first, IllegalStateException("late")) {
            harness.runtimeManager.synthGate = it
        }
        assertNull(harness.viewModel.uiState.value.vieNeuDownloadError)
    }

    /** Turbo: báo có tiếng của giọng A tới sau khi đã bấm giọng B thì không đổi trạng thái của B. */
    @Test
    fun `late turbo start of the first voice leaves the second loading`() = runTest {
        val (harness, voices) = readyTurboHarness()
        val first = CompletableDeferred<Unit>()
        harness.turboRuntime!!.synthGate = first
        harness.turboPlayer!!.playGate = CompletableDeferred()

        assertLateFirstVoiceIsIgnored(harness, voices, first) { harness.turboRuntime.synthGate = it }
        assertFalse(harness.turboPlayer.isOpen)
    }

    /** Turbo: lỗi của giọng A tới sau khi đã bấm giọng B thì không hiện và không xóa trạng thái của B. */
    @Test
    fun `late turbo failure of the first voice leaves the second loading`() = runTest {
        val (harness, voices) = readyTurboHarness()
        val first = CompletableDeferred<Unit>()
        harness.turboRuntime!!.synthGate = first

        assertLateFirstVoiceIsIgnored(harness, voices, first, IllegalStateException("late")) {
            harness.turboRuntime.synthGate = it
        }
        assertNull(harness.viewModel.uiState.value.vieNeuTurboDownloadError)
        assertFalse(harness.turboPlayer!!.isOpen)
    }

    /**
     * Giọng A gửi cập nhật từ luồng nền nhưng main thread chưa kịp xử lý thì người dùng bấm giọng B. B phải vẫn đang
     * tải, và đóng danh sách phải dừng được B.
     *
     * @param harness Bộ test có engine đang chờ ở [first].
     * @param voices Mã các giọng.
     * @param first Cổng giữ giọng A.
     * @param failure Lỗi của giọng A, `null` khi A phát bình thường.
     * @param holdNext Đặt cổng mới để giữ giọng B ở lúc đang tải.
     */
    private fun TestScope.assertLateFirstVoiceIsIgnored(
        harness: TestHarness,
        voices: List<String>,
        first: CompletableDeferred<Unit>,
        failure: Throwable? = null,
        holdNext: (CompletableDeferred<Unit>) -> Unit,
    ) {
        val viewModel = harness.viewModel
        viewModel.toggleDialogueVoicePreview(VoicePreview.DIALOGUE, voices[1])
        if (failure == null) first.complete(Unit) else first.completeExceptionally(failure)
        holdNext(CompletableDeferred())
        viewModel.toggleDialogueVoicePreview(VoicePreview.DIALOGUE, voices[2])
        runCurrent()

        assertEquals(VoicePreview(VoicePreview.DIALOGUE, voices[2]), viewModel.uiState.value.dialoguePreview)
        assertTrue(viewModel.uiState.value.isPlaying)

        viewModel.stopDialogueVoicePreview()
        runCurrent()
        assertNull(viewModel.uiState.value.dialoguePreview)
        assertFalse(viewModel.uiState.value.isPlaying)
    }

    /** Nano: giọng A đã bị thay nhưng máy đọc của nó lỗi muộn, khi giọng B đang tải. */
    @Test
    fun `nano failure arriving after the second voice began is dropped`() = runTest {
        val (harness, voices) = readyNanoHarness()

        assertFailureAfterReplacementIsDropped(harness, voices, { harness.runtimeManager.beforeSynth = it }) {
            it.vieNeuDownloadError
        }
    }

    /** Turbo: giọng A đã bị thay nhưng máy đọc của nó lỗi muộn, khi giọng B đang tải. */
    @Test
    fun `turbo failure arriving after the second voice began is dropped`() = runTest {
        val (harness, voices) = readyTurboHarness()

        assertFailureAfterReplacementIsDropped(harness, voices, { harness.turboRuntime!!.beforeSynth = it }) {
            it.vieNeuTurboDownloadError
        }
    }

    /**
     * Máy đọc của giọng A không dừng ngay khi bị hủy và ném lỗi sau khi giọng B đã bắt đầu.
     *
     * @param harness Bộ test.
     * @param voices Mã các giọng.
     * @param setBeforeSynth Đặt việc chạy ngay trước khi tổng hợp.
     * @param errorOf Lỗi đang hiện của engine được thử.
     */
    private fun TestScope.assertFailureAfterReplacementIsDropped(
        harness: TestHarness,
        voices: List<String>,
        setBeforeSynth: (suspend () -> Unit) -> Unit,
        errorOf: (AudioSettingsUiState) -> String?,
    ) {
        val viewModel = harness.viewModel
        val slow = CompletableDeferred<Unit>()
        setBeforeSynth { withContext(NonCancellable) { slow.await() } }
        viewModel.toggleDialogueVoicePreview(VoicePreview.DIALOGUE, voices[1])
        viewModel.toggleDialogueVoicePreview(VoicePreview.DIALOGUE, voices[2])
        runCurrent()

        setBeforeSynth { CompletableDeferred<Unit>().await() }
        slow.completeExceptionally(IllegalStateException("late"))
        runCurrent()

        assertNull(errorOf(viewModel.uiState.value))
        assertEquals(VoicePreview(VoicePreview.DIALOGUE, voices[2]), viewModel.uiState.value.dialoguePreview)
        assertTrue(viewModel.uiState.value.isPlaying)

        viewModel.stopDialogueVoicePreview()
        runCurrent()
        assertNull(viewModel.uiState.value.dialoguePreview)
        assertFalse(viewModel.uiState.value.isPlaying)
    }

    /**
     * Lần cũ dừng chậm: máy đọc chưa trả về dù đã bị hủy. Lần mới phải chờ lần cũ đóng track rồi mới mở track của mình.
     */
    @Test
    fun `second turbo voice opens its track only after the first has released`() = runTest {
        val (harness, voices) = readyTurboHarness()
        val player = harness.turboPlayer!!
        val slowStop = CompletableDeferred<Unit>()
        harness.turboRuntime!!.beforeSynth = { withContext(NonCancellable) { slowStop.await() } }
        player.playGate = CompletableDeferred()

        harness.viewModel.toggleDialogueVoicePreview(VoicePreview.DIALOGUE, voices[1])
        harness.viewModel.toggleDialogueVoicePreview(VoicePreview.DIALOGUE, voices[2])
        // Lần thứ ba thay lần thứ hai còn đang chờ, vẫn phải chờ lần đầu.
        harness.viewModel.toggleDialogueVoicePreview(VoicePreview.DIALOGUE, voices[3])
        runCurrent()
        assertEquals(1, player.openCount)

        slowStop.complete(Unit)
        runCurrent()
        assertEquals(2, player.openCount)
        assertTrue(player.isOpen)
        assertEquals(
            VoicePreview(VoicePreview.DIALOGUE, voices[3], isLoading = false),
            harness.viewModel.uiState.value.dialoguePreview,
        )
    }

    /**
     * Màn cài đặt đang dùng giọng Turbo đã tải.
     *
     * @param previewDispatcher Luồng nghe thử. Test bấm dừng ngay trong lúc chạy cần [mainDispatcher], vì
     *   `Unconfined` chạy trước khi màn hình kịp giữ job để hủy.
     * @return Bộ test và mã các giọng Turbo.
     */
    private fun TestScope.readyTurboHarness(
        previewDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    ): Pair<TestHarness, List<String>> {
        val voices = TtsVoiceCatalog.vieNeuTurboVoices.map { it.id }
        val harness = buildHarness(
            initialSettings = TtsSettings(isConfigured = true, isAiVoice = true, voiceId = voices[0]),
            isVieNeuReady = true,
            withTurbo = true,
            isTurboReady = true,
            previewDispatcher = previewDispatcher,
        )
        advanceUntilIdle()
        return harness to voices
    }
}
