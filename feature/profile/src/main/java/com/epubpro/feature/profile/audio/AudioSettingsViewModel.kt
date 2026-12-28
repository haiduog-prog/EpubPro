package com.epubpro.feature.profile.audio

import android.content.Context
import android.media.AudioManager
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.components.VoicePreview
import com.epubpro.core.designsystem.components.VoicePreviewStatus
import com.epubpro.core.designsystem.components.statusOf
import com.epubpro.core.reader.tts.AndroidNativeTtsEngine
import com.epubpro.core.reader.tts.SpeechPlanner
import com.epubpro.core.reader.tts.TtsEngine
import com.epubpro.core.reader.tts.TtsSentenceSegmenter
import com.epubpro.core.reader.tts.describe
import com.epubpro.core.storage.TtsBubblePowerMode
import com.epubpro.core.storage.TtsBubblePreferencesManager
import com.epubpro.core.storage.TtsPreferencesManager
import com.epubpro.core.tts.ChunkGap
import com.epubpro.core.tts.PreparedChunk
import com.epubpro.core.tts.SherpaTtsEngine
import com.epubpro.core.tts.TtsVoiceCatalog
import com.epubpro.core.tts.VieNeuDeviceSupportChecker
import com.epubpro.core.tts.VieNeuDownloadCoordinator
import com.epubpro.core.tts.VieNeuDownloadFailure
import com.epubpro.core.tts.VieNeuDownloadState
import com.epubpro.core.tts.VieNeuModelDownloader
import com.epubpro.core.tts.VieNeuNanoEngine
import com.epubpro.core.tts.VieNeuPcmPlayer
import com.epubpro.core.tts.VieNeuRuntimeManager
import com.epubpro.core.tts.VieNeuTurboDownloadCoordinator
import com.epubpro.core.tts.VieNeuTurboEngine
import com.epubpro.core.tts.VieNeuTurboModelDownloader
import com.epubpro.core.tts.VieNeuTurboParams
import com.epubpro.core.tts.VieNeuTurboRuntimeManager
import com.epubpro.core.tts.VoiceModelDownloader
import com.epubpro.domain.model.AiTtsBackend
import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.model.TtsSettings
import com.epubpro.domain.model.TtsSpeechPart
import com.epubpro.domain.model.TtsVoice
import com.epubpro.domain.model.VieNeuQualityPreset
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import kotlin.math.roundToInt

/**
 * Mục hiển thị một giọng đọc AI offline trên màn hình Cài đặt âm thanh.
 *
 * @property id Mã định danh giọng đọc (`"vieneu:..."` cho VieNeu hoặc ID Sherpa).
 * @property name Tên hiển thị cho người dùng.
 * @property size Dung lượng tải ước tính của giọng hoặc gói dùng chung.
 * @property isDownloaded Trạng thái đã tải sẵn sàng để đọc ngoại tuyến.
 * @property backend Công nghệ AI sử dụng ([AiTtsBackend]).
 * @property description Mô tả vùng miền và phong cách đọc (nếu có).
 */
data class AiVoiceUiItem(
    val id: String,
    val name: String,
    val size: String,
    val isDownloaded: Boolean,
    val backend: AiTtsBackend = AiTtsBackend.SHERPA_VITS,
    val description: String = "",
)

/**
 * Trạng thái UI đầy đủ cho màn hình Cài đặt Âm thanh TTS.
 */
data class AudioSettingsUiState(
    val isAiVoice: Boolean = false,
    val selectedAiBackend: AiTtsBackend = AiTtsBackend.VIENEU_NANO,
    val isVieNeuSupported: Boolean = true,
    val language: String = "vi",
    val selectedVoiceId: String? = null,
    val aiVoices: List<AiVoiceUiItem> = emptyList(),
    val systemVoices: List<TtsVoice> = emptyList(),
    val isSystemTtsReady: Boolean = false,
    val isSystemTtsUnavailable: Boolean = false,
    val isModelDownloaded: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val downloadError: String? = null,
    val isVieNeuDownloading: Boolean = false,
    val isVieNeuModelReady: Boolean = false,
    val vieNeuDownloadProgress: Float = 0f,
    val vieNeuCurrentFile: String = "",
    val vieNeuDownloadedMb: Int = 0,
    val vieNeuTotalMb: Int = DEFAULT_TOTAL_MB,
    val vieNeuDownloadError: String? = null,
    val vieNeuPreset: VieNeuQualityPreset = VieNeuQualityPreset.FAST,
    val vieNeuSteps: Int = TtsSettings.DEFAULT_VIENEU_STEPS,
    val vieNeuCfg: Float = TtsSettings.DEFAULT_VIENEU_CFG,
    val vieNeuSway: Float = TtsSettings.DEFAULT_VIENEU_SWAY,
    val vieNeuThreads: Int = TtsSettings.DEFAULT_VIENEU_THREADS,
    val isVieNeuTurboAvailable: Boolean = false,
    val isVieNeuTurboDownloading: Boolean = false,
    val isVieNeuTurboModelReady: Boolean = false,
    val vieNeuTurboDownloadProgress: Float = 0f,
    val vieNeuTurboCurrentFile: String = "",
    val vieNeuTurboDownloadedMb: Int = 0,
    val vieNeuTurboTotalMb: Int = 0,
    val vieNeuTurboDownloadError: String? = null,
    val isPlaying: Boolean = false,
    val dialoguePreview: VoicePreview? = null,
    val speechSpeed: Float = 1.0f,
    val speechPitch: Float = 1.0f,
    val isBubbleEnabled: Boolean = false,
    val isBubbleEnablePending: Boolean = false,
    val bubblePowerMode: TtsBubblePowerMode = TtsBubblePowerMode.ALWAYS_ON,
    val mediaButtonsSkipChapter: Boolean = false,
    val headsetNextMarksPlace: Boolean = false,
    val rewindsAfterBreak: Boolean = true,
    val fadesBeforeSleep: Boolean = false,
    val dialogueVoiceId: String? = null,
    val femaleDialogueVoiceId: String? = null,
    val readsWithEmotion: Boolean = false,
) {
    /**
     * Danh sách giọng AI thuộc riêng backend đang chọn ([selectedAiBackend]).
     */
    val filteredAiVoices: List<AiVoiceUiItem>
        get() = aiVoices.filter { it.backend == selectedAiBackend }

    private companion object {
        const val DEFAULT_TOTAL_MB = 345
    }
}

/**
 * ViewModel điều phối cài đặt giọng đọc hệ thống, Sherpa VITS, VieNeu-TTS v3-Nano và bong bóng điều khiển.
 */
@HiltViewModel
class AudioSettingsViewModel internal constructor(
    private val voiceModelDownloader: VoiceModelDownloader,
    private val ttsEngine: SherpaTtsEngine,
    private val preferencesManager: TtsPreferencesManager,
    private val bubblePreferencesManager: TtsBubblePreferencesManager,
    private val vieNeuDownloadCoordinator: VieNeuDownloadCoordinator,
    private val vieNeuRuntimeManager: VieNeuRuntimeManager,
    private val vieNeuDeviceSupportChecker: VieNeuDeviceSupportChecker,
    nativeTtsEngineFactory: () -> TtsEngine,
    private val vieNeuPcmPlayer: VieNeuPcmPlayer,
    private val resolveString: (Int, Array<out Any>) -> String,
    private val previewAudioDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    private val vieNeuTurboDownloadCoordinator: VieNeuDownloadCoordinator? = null,
    private val vieNeuTurboRuntimeManager: VieNeuTurboRuntimeManager? = null,
    private val vieNeuTurboPcmPlayer: VieNeuPcmPlayer? = null,
) : ViewModel() {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        voiceModelDownloader: VoiceModelDownloader,
        ttsEngine: SherpaTtsEngine,
        preferencesManager: TtsPreferencesManager,
        bubblePreferencesManager: TtsBubblePreferencesManager,
        vieNeuDownloadCoordinator: VieNeuDownloadCoordinator,
        vieNeuRuntimeManager: VieNeuRuntimeManager,
        vieNeuDeviceSupportChecker: VieNeuDeviceSupportChecker,
        vieNeuTurboDownloadCoordinator: VieNeuTurboDownloadCoordinator,
        vieNeuTurboRuntimeManager: VieNeuTurboRuntimeManager,
    ) : this(
        voiceModelDownloader = voiceModelDownloader,
        ttsEngine = ttsEngine,
        preferencesManager = preferencesManager,
        bubblePreferencesManager = bubblePreferencesManager,
        vieNeuDownloadCoordinator = vieNeuDownloadCoordinator,
        vieNeuRuntimeManager = vieNeuRuntimeManager,
        vieNeuDeviceSupportChecker = vieNeuDeviceSupportChecker,
        nativeTtsEngineFactory = { AndroidNativeTtsEngine(context.applicationContext) },
        // Xin audio focus để sách đang nghe tạm dừng trong lúc nghe thử rồi tự đọc tiếp.
        vieNeuPcmPlayer = VieNeuPcmPlayer(audioManager = context.getSystemService(AudioManager::class.java)),
        resolveString = { resId, args ->
            if (args.isEmpty()) context.getString(resId) else context.getString(resId, *args)
        },
        previewAudioDispatcher = Dispatchers.IO,
        vieNeuTurboDownloadCoordinator = vieNeuTurboDownloadCoordinator,
        vieNeuTurboRuntimeManager = vieNeuTurboRuntimeManager,
        vieNeuTurboPcmPlayer = VieNeuPcmPlayer(
            sampleRate = VieNeuTurboEngine.SAMPLE_RATE,
            audioManager = context.getSystemService(AudioManager::class.java),
        ),
    )

    companion object {
        private const val TAG = "EpubProTTS"
        private const val BYTES_PER_MB = 1_000_000L

        private fun logDebug(message: String) {
            try {
                Log.d(TAG, message)
            } catch (_: Throwable) {
                // Bỏ qua khi chạy pure JVM unit test không có Android Log stub
            }
        }

        private fun logError(message: String, throwable: Throwable) {
            try {
                Log.e(TAG, message, throwable)
            } catch (_: Throwable) {
                // Bỏ qua khi chạy pure JVM unit test không có Android Log stub
            }
        }
    }

    private val nativeTtsEngine: TtsEngine = nativeTtsEngineFactory()
    private val initialBubblePreferences = bubblePreferencesManager.getPreferences()
    private val supportsVieNeu = vieNeuDeviceSupportChecker.isSupported()
    private val supportsVieNeuTurbo = supportsVieNeu && vieNeuTurboDownloadCoordinator != null && vieNeuTurboRuntimeManager != null
    private var previewJob: Job? = null

    /** Số của lần nghe thử hiện tại, đổi ngay khi dừng. Chỉ đọc và ghi trên main thread. */
    private var previewSession = 0L

    /** Lần nghe thử mới chờ lần cũ đóng track xong, nếu không lần cũ dừng trễ sẽ đóng nhầm track của lần mới. */
    private val previewAudioLock = Mutex()

    private val _uiState = MutableStateFlow(
        AudioSettingsUiState(
            isVieNeuSupported = supportsVieNeu,
            isVieNeuTurboAvailable = supportsVieNeuTurbo,
            selectedAiBackend = if (supportsVieNeu) AiTtsBackend.VIENEU_NANO else AiTtsBackend.SHERPA_VITS,
            isBubbleEnabled = initialBubblePreferences.enabled,
            isBubbleEnablePending = initialBubblePreferences.pendingEnable,
            bubblePowerMode = initialBubblePreferences.powerMode,
            mediaButtonsSkipChapter = preferencesManager.mediaButtonsSkipChapter,
            headsetNextMarksPlace = preferencesManager.headsetNextMarksPlace,
            rewindsAfterBreak = preferencesManager.rewindsAfterBreak,
            fadesBeforeSleep = preferencesManager.fadesBeforeSleep,
        ),
    )
    val uiState: StateFlow<AudioSettingsUiState> = _uiState.asStateFlow()

    init {
        val initialSettings = preferencesManager.getSettings()
        val validInitialAi = resolvePlayableAiVoiceId(initialSettings.voiceId) != null
        if (initialSettings.isAiVoice && !validInitialAi) {
            preferencesManager.saveSettings(
                initialSettings.copy(isAiVoice = false, voiceId = null),
            )
        }

        val effectiveInitialSettings = preferencesManager.getSettings()
        nativeTtsEngine.setLanguage(effectiveInitialSettings.language)
        nativeTtsEngine.initialize(
            onReady = {
                _uiState.value = _uiState.value.copy(
                    isSystemTtsReady = true,
                    isSystemTtsUnavailable = false,
                )
                applyNativeSettings()
                refreshSystemVoices()
            },
            onError = { error ->
                logDebug("System TTS init failed: $error")
                _uiState.value = _uiState.value.copy(
                    isSystemTtsReady = false,
                    isSystemTtsUnavailable = true,
                )
            },
        )

        refreshAiVoices()

        viewModelScope.launch {
            preferencesManager.settingsFlow.collect { settings ->
                val current = _uiState.value
                val keepingUnpersistedAiDraft = current.isAiVoice && !settings.isAiVoice &&
                    resolvePlayableAiVoiceId(current.selectedVoiceId) == null
                val resolvedBackend = if (keepingUnpersistedAiDraft) {
                    current.selectedAiBackend
                } else {
                    resolveBackendForVoice(
                        voiceId = settings.voiceId,
                        fallback = current.selectedAiBackend,
                    )
                }
                val selectedVoiceId = when {
                    keepingUnpersistedAiDraft -> current.selectedVoiceId
                    settings.isAiVoice -> resolveValidAiVoiceId(settings.voiceId)
                    else -> settings.voiceId
                }
                val effectiveIsAiVoice = keepingUnpersistedAiDraft || settings.isAiVoice
                _uiState.value = current.copy(
                    isAiVoice = effectiveIsAiVoice,
                    selectedAiBackend = resolvedBackend,
                    language = if (effectiveIsAiVoice) "vi" else settings.language,
                    selectedVoiceId = selectedVoiceId,
                    speechSpeed = settings.speed,
                    speechPitch = if (effectiveIsAiVoice) 1.0f else settings.pitch,
                    vieNeuPreset = settings.vieNeuPreset,
                    vieNeuSteps = settings.vieNeuSteps,
                    vieNeuCfg = settings.vieNeuCfg,
                    vieNeuSway = settings.vieNeuSway,
                    vieNeuThreads = settings.vieNeuThreads,
                    dialogueVoiceId = settings.dialogueVoiceId,
                    femaleDialogueVoiceId = settings.femaleDialogueVoiceId,
                    readsWithEmotion = settings.readsWithEmotion,
                    downloadError = null,
                )
                refreshAiVoices()
                applyNativeSettings()
                refreshSystemVoices()
            }
        }

        viewModelScope.launch {
            bubblePreferencesManager.preferencesFlow.collect { preferences ->
                _uiState.value = _uiState.value.copy(
                    isBubbleEnabled = preferences.enabled,
                    isBubbleEnablePending = preferences.pendingEnable,
                    bubblePowerMode = preferences.powerMode,
                )
            }
        }

        viewModelScope.launch {
            vieNeuDownloadCoordinator.state.collect { dlState ->
                applyVieNeuDownloadState(dlState)
            }
        }

        vieNeuTurboDownloadCoordinator?.let { coordinator ->
            viewModelScope.launch {
                coordinator.state.collect { dlState -> applyVieNeuTurboDownloadState(dlState) }
            }
        }
    }

    /**
     * Đồng bộ trạng thái tải gói VieNeu Turbo vào [AudioSettingsUiState].
     *
     * @param dlState Trạng thái tải hiện tại của gói VieNeu Turbo.
     */
    private fun applyVieNeuTurboDownloadState(dlState: VieNeuDownloadState) {
        val totalBytes = (dlState as? VieNeuDownloadState.Downloading)?.progress?.totalBytes
            ?: VieNeuTurboModelDownloader.TURBO_ARTIFACTS.sumOf { it.expectedBytes }
        val totalMb = (totalBytes / BYTES_PER_MB).toInt().coerceAtLeast(1)
        _uiState.update { current ->
            when (dlState) {
                is VieNeuDownloadState.Idle -> current.copy(
                    isVieNeuTurboDownloading = false,
                    isVieNeuTurboModelReady = dlState.inventory.isReady,
                    vieNeuTurboDownloadProgress = if (dlState.inventory.isReady) 1f else 0f,
                    vieNeuTurboCurrentFile = "",
                    vieNeuTurboDownloadedMb = (dlState.inventory.existingBytes / BYTES_PER_MB).toInt(),
                    vieNeuTurboTotalMb = totalMb,
                    vieNeuTurboDownloadError = null,
                )
                is VieNeuDownloadState.Downloading -> current.copy(
                    isVieNeuTurboDownloading = true,
                    isVieNeuTurboModelReady = false,
                    vieNeuTurboDownloadProgress = dlState.progress.fraction,
                    vieNeuTurboCurrentFile = dlState.progress.currentFile,
                    vieNeuTurboDownloadedMb = (dlState.progress.downloadedBytes / BYTES_PER_MB).toInt(),
                    vieNeuTurboTotalMb = totalMb,
                    vieNeuTurboDownloadError = null,
                )
                is VieNeuDownloadState.Ready -> current.copy(
                    isVieNeuTurboDownloading = false,
                    isVieNeuTurboModelReady = true,
                    vieNeuTurboDownloadProgress = 1f,
                    vieNeuTurboCurrentFile = "",
                    vieNeuTurboDownloadedMb = totalMb,
                    vieNeuTurboTotalMb = totalMb,
                    vieNeuTurboDownloadError = null,
                )
                is VieNeuDownloadState.Error -> current.copy(
                    isVieNeuTurboDownloading = false,
                    isVieNeuTurboModelReady = dlState.inventory.isReady,
                    vieNeuTurboDownloadProgress = 0f,
                    vieNeuTurboCurrentFile = "",
                    vieNeuTurboDownloadedMb = (dlState.inventory.existingBytes / BYTES_PER_MB).toInt(),
                    vieNeuTurboTotalMb = totalMb,
                    vieNeuTurboDownloadError = downloadErrorText(dlState),
                )
            }
        }
        refreshAiVoices()
        if (dlState is VieNeuDownloadState.Ready &&
            _uiState.value.isAiVoice &&
            TtsSettings.isVieNeuTurboVoiceId(_uiState.value.selectedVoiceId)
        ) {
            saveSettings()
        }
    }

    /**
     * Câu báo lỗi tải gói giọng VieNeu; chi tiết kỹ thuật chỉ ghi log.
     *
     * @param error Trạng thái lỗi từ bộ điều phối tải.
     * @return Câu hiển thị dưới thẻ gói giọng.
     */
    private fun downloadErrorText(error: VieNeuDownloadState.Error): String {
        error.cause?.let { logError("VieNeu package download failed", it) }
        val messageRes = when (error.reason) {
            VieNeuDownloadFailure.UNSUPPORTED_DEVICE -> R.string.audio_ai_vieneu_unsupported
            VieNeuDownloadFailure.INCOMPLETE -> R.string.audio_vieneu_download_incomplete
            VieNeuDownloadFailure.DOWNLOAD_FAILED -> R.string.audio_vieneu_download_failed
        }
        return resolveString(messageRes, emptyArray())
    }

    /** Model VieNeu Turbo đã tải đủ trên máy chưa. */
    private fun isVieNeuTurboReady(): Boolean =
        supportsVieNeuTurbo && (vieNeuTurboDownloadCoordinator?.state?.value?.isReady == true || vieNeuTurboRuntimeManager?.isModelReady() == true)

    /**
     * Đồng bộ trạng thái tải từ [VieNeuDownloadCoordinator] vào [AudioSettingsUiState].
     *
     * @param dlState Trạng thái tải hiện tại của gói VieNeu-TTS v3-Nano.
     */
    private fun applyVieNeuDownloadState(dlState: VieNeuDownloadState) {
        val totalMb = (VieNeuModelDownloader.TOTAL_EXPECTED_BYTES / BYTES_PER_MB).toInt().coerceAtLeast(1)
        when (dlState) {
            is VieNeuDownloadState.Idle -> {
                _uiState.value = _uiState.value.copy(
                    isVieNeuDownloading = false,
                    isVieNeuModelReady = dlState.inventory.isReady,
                    vieNeuDownloadProgress = if (dlState.inventory.isReady) 1f else 0f,
                    vieNeuCurrentFile = "",
                    vieNeuDownloadedMb = (dlState.inventory.existingBytes / BYTES_PER_MB).toInt(),
                    vieNeuTotalMb = totalMb,
                    vieNeuDownloadError = null,
                )
            }
            is VieNeuDownloadState.Downloading -> {
                _uiState.value = _uiState.value.copy(
                    isVieNeuDownloading = true,
                    isVieNeuModelReady = false,
                    vieNeuDownloadProgress = dlState.progress.fraction,
                    vieNeuCurrentFile = dlState.progress.currentFile,
                    vieNeuDownloadedMb = (dlState.progress.downloadedBytes / BYTES_PER_MB).toInt(),
                    vieNeuTotalMb = (dlState.progress.totalBytes / BYTES_PER_MB).toInt().coerceAtLeast(1),
                    vieNeuDownloadError = null,
                )
            }
            is VieNeuDownloadState.Ready -> {
                _uiState.value = _uiState.value.copy(
                    isVieNeuDownloading = false,
                    isVieNeuModelReady = true,
                    vieNeuDownloadProgress = 1f,
                    vieNeuCurrentFile = "",
                    vieNeuDownloadedMb = totalMb,
                    vieNeuTotalMb = totalMb,
                    vieNeuDownloadError = null,
                )
            }
            is VieNeuDownloadState.Error -> {
                _uiState.value = _uiState.value.copy(
                    isVieNeuDownloading = false,
                    isVieNeuModelReady = dlState.inventory.isReady,
                    vieNeuDownloadProgress = 0f,
                    vieNeuCurrentFile = "",
                    vieNeuDownloadedMb = (dlState.inventory.existingBytes / BYTES_PER_MB).toInt(),
                    vieNeuTotalMb = totalMb,
                    vieNeuDownloadError = downloadErrorText(dlState),
                )
            }
        }
        refreshAiVoices()
        if (dlState is VieNeuDownloadState.Ready &&
            _uiState.value.isAiVoice &&
            TtsSettings.isVieNeuVoiceId(_uiState.value.selectedVoiceId)
        ) {
            saveSettings()
        }
    }

    /**
     * Lưu toàn bộ cấu hình giọng đọc hiện tại vào [TtsPreferencesManager].
     * Chỉ persist giọng AI khi model tương ứng đã tải sẵn sàng để đảm bảo cấu hình lưu luôn phát được.
     */
    private fun saveSettings() {
        val state = _uiState.value
        val validAi = if (state.isAiVoice) resolvePlayableAiVoiceId(state.selectedVoiceId) != null else true
        val existing = preferencesManager.getSettings()
        preferencesManager.saveSettings(
            existing.copy(
                isConfigured = if (validAi) true else existing.isConfigured,
                isAiVoice = if (validAi) state.isAiVoice else existing.isAiVoice,
                language = when {
                    !validAi -> existing.language
                    state.isAiVoice -> "vi"
                    else -> state.language
                },
                voiceId = if (validAi) state.selectedVoiceId else existing.voiceId,
                speed = state.speechSpeed,
                pitch = if (state.isAiVoice) 1.0f else state.speechPitch,
                vieNeuPreset = state.vieNeuPreset,
                vieNeuSteps = state.vieNeuSteps,
                vieNeuCfg = state.vieNeuCfg,
                vieNeuSway = state.vieNeuSway,
                vieNeuThreads = state.vieNeuThreads,
                dialogueVoiceId = state.dialogueVoiceId,
                femaleDialogueVoiceId = state.femaleDialogueVoiceId,
                readsWithEmotion = state.readsWithEmotion,
            ),
        )
    }

    /**
     * Nạp lại trạng thái tải của toàn bộ giọng VieNeu v3-Nano và Sherpa VITS từ đĩa.
     */
    private fun refreshAiVoices() {
        val isVieNeuReady = vieNeuDownloadCoordinator.state.value.isReady || vieNeuRuntimeManager.isModelReady()
        val vieNeuVoices = if (supportsVieNeu) {
            TtsVoiceCatalog.vieNeuVoices.map { model ->
                AiVoiceUiItem(
                    id = model.id,
                    name = model.displayName,
                    size = TtsVoiceCatalog.VIENEU_SHARED_PACKAGE_SIZE,
                    isDownloaded = isVieNeuReady,
                    backend = AiTtsBackend.VIENEU_NANO,
                    description = model.describe { resolveString(it, emptyArray()) },
                )
            }
        } else {
            emptyList()
        }

        val sherpaVoices = TtsVoiceCatalog.aiVoices.map { model ->
            AiVoiceUiItem(
                id = model.id,
                name = model.displayName,
                size = model.downloadSize,
                isDownloaded = voiceModelDownloader.isModelDownloaded(model.id),
                backend = AiTtsBackend.SHERPA_VITS,
            )
        }

        val turboReady = isVieNeuTurboReady()
        val turboVoices = if (supportsVieNeuTurbo) {
            TtsVoiceCatalog.vieNeuTurboVoices.map { model ->
                AiVoiceUiItem(
                    id = model.id,
                    name = model.displayName,
                    size = TtsVoiceCatalog.VIENEU_TURBO_PACKAGE_SIZE,
                    isDownloaded = turboReady,
                    backend = AiTtsBackend.VIENEU_TURBO,
                    description = model.describe { resolveString(it, emptyArray()) },
                )
            }
        } else {
            emptyList()
        }

        val allVoices = turboVoices + vieNeuVoices + sherpaVoices
        val selectedVoice = allVoices.firstOrNull { it.id == _uiState.value.selectedVoiceId }
        _uiState.value = _uiState.value.copy(
            aiVoices = allVoices,
            isVieNeuModelReady = isVieNeuReady,
            isVieNeuTurboModelReady = turboReady,
            isModelDownloaded = selectedVoice?.isDownloaded == true,
            downloadProgress = if (selectedVoice?.backend == AiTtsBackend.SHERPA_VITS && selectedVoice.isDownloaded) {
                1f
            } else {
                0f
            },
        )
    }

    /**
     * Lấy danh sách giọng đọc hệ thống theo ngôn ngữ hiện tại.
     */
    private fun refreshSystemVoices() {
        if (!_uiState.value.isSystemTtsReady) return
        val voices = nativeTtsEngine.getAvailableVoices(_uiState.value.language)
        _uiState.value = _uiState.value.copy(systemVoices = voices)
    }

    /**
     * Áp dụng ngôn ngữ, tốc độ, cao độ và giọng đọc cho [nativeTtsEngine].
     */
    private fun applyNativeSettings() {
        val state = _uiState.value
        if (!state.isSystemTtsReady) return
        nativeTtsEngine.setLanguage(state.language)
        nativeTtsEngine.setSpeed(state.speechSpeed)
        nativeTtsEngine.setPitch(state.speechPitch)
        nativeTtsEngine.setVoice(state.selectedVoiceId.takeUnless { state.isAiVoice })
    }

    /**
     * Chuyển đổi giữa chế độ Giọng AI offline và Giọng hệ thống.
     *
     * @param isAi `true` để dùng giọng AI offline, `false` để dùng giọng hệ thống Android.
     */
    fun onAiVoiceToggled(isAi: Boolean) {
        if (_uiState.value.isAiVoice == isAi) return
        logDebug("onAiVoiceToggled: $isAi")
        stopActivePreview()

        val nextBackend = if (supportsVieNeu) _uiState.value.selectedAiBackend else AiTtsBackend.SHERPA_VITS
        val nextVoiceId = if (isAi) {
            defaultVoiceForBackend(nextBackend)
        } else {
            null
        }

        _uiState.value = _uiState.value.copy(
            isAiVoice = isAi,
            selectedAiBackend = nextBackend,
            language = if (isAi) "vi" else _uiState.value.language,
            selectedVoiceId = nextVoiceId,
            speechPitch = if (isAi) 1.0f else _uiState.value.speechPitch,
            downloadError = null,
        )
        if (isAi) refreshAiVoices() else refreshSystemVoices()
        saveSettings()
    }

    /**
     * Chuyển đổi giữa hai backend AI là [AiTtsBackend.VIENEU_NANO] và [AiTtsBackend.SHERPA_VITS].
     *
     * @param backend Backend AI đích mà người dùng vừa chọn.
     */
    fun onAiBackendSelected(backend: AiTtsBackend) {
        if (backend == AiTtsBackend.VIENEU_TURBO && !supportsVieNeuTurbo) {
            _uiState.value = _uiState.value.copy(
                vieNeuTurboDownloadError = resolveString(R.string.audio_ai_vieneu_unsupported, emptyArray()),
            )
            return
        }
        if (backend == AiTtsBackend.VIENEU_NANO && !supportsVieNeu) {
            _uiState.value = _uiState.value.copy(
                vieNeuDownloadError = resolveString(R.string.audio_ai_vieneu_unsupported, emptyArray()),
            )
            return
        }
        if (_uiState.value.isAiVoice && _uiState.value.selectedAiBackend == backend) return

        stopActivePreview()
        val nextVoiceId = defaultVoiceForBackend(backend)
        _uiState.value = _uiState.value.copy(
            isAiVoice = true,
            selectedAiBackend = backend,
            language = "vi",
            selectedVoiceId = nextVoiceId,
            speechPitch = 1.0f,
            downloadError = null,
        )
        refreshAiVoices()
        saveSettings()
    }

    /**
     * Đổi ngôn ngữ đọc (chỉ áp dụng khi dùng giọng hệ thống).
     *
     * @param language Mã ngôn ngữ (`"vi"` hoặc `"en"`).
     */
    fun onLanguageChanged(language: String) {
        val supportedLanguage = if (_uiState.value.isAiVoice) "vi" else language.takeIf { it == "en" } ?: "vi"
        if (_uiState.value.language == supportedLanguage) return
        _uiState.value = _uiState.value.copy(
            language = supportedLanguage,
            selectedVoiceId = null,
            downloadError = null,
        )
        nativeTtsEngine.setLanguage(supportedLanguage)
        nativeTtsEngine.setVoice(null)
        refreshSystemVoices()
        saveSettings()
    }

    /**
     * Chọn giọng đọc cụ thể cho backend AI hiện tại hoặc giọng hệ thống.
     *
     * @param voiceId Mã định danh giọng đọc cần chọn.
     */
    fun onVoiceSelected(voiceId: String?) {
        val state = _uiState.value
        val validVoiceId = if (state.isAiVoice) {
            resolveValidAiVoiceId(voiceId)
        } else {
            voiceId?.takeIf { id -> state.systemVoices.any { it.id == id } }
        }
        logDebug("onVoiceSelected: $validVoiceId")
        stopActivePreview()
        val nextBackend = if (state.isAiVoice) {
            resolveBackendForVoice(validVoiceId, state.selectedAiBackend)
        } else {
            state.selectedAiBackend
        }
        // Không dùng lại `state`: nó đọc trước khi dừng nên còn giữ trạng thái đang nghe thử.
        _uiState.update {
            it.copy(selectedAiBackend = nextBackend, selectedVoiceId = validVoiceId, downloadError = null)
        }
        if (state.isAiVoice) refreshAiVoices() else applyNativeSettings()
        saveSettings()
    }

    /**
     * Chọn giọng đọc lời thoại; lưu ngay nên có hiệu lực cả khi đang nghe.
     *
     * @param voiceId Mã giọng VieNeu, hoặc `null` để đọc bằng giọng người dẫn.
     */
    fun onDialogueVoiceSelected(voiceId: String?) {
        stopActivePreview()
        _uiState.update { it.copy(dialogueVoiceId = voiceId) }
        saveSettings()
    }

    /**
     * Chọn giọng đọc lời thoại của nhân vật nữ.
     *
     * @param voiceId Mã giọng VieNeu, hoặc `null` để đọc bằng giọng lời thoại.
     */
    fun onFemaleDialogueVoiceSelected(voiceId: String?) {
        stopActivePreview()
        _uiState.update { it.copy(femaleDialogueVoiceId = voiceId) }
        saveSettings()
    }

    /**
     * Bật hoặc tắt việc thể hiện tiếng cười, thở dài, hắng giọng mà truyện nhắc tới.
     *
     * @param enabled `true` để đọc có cảm xúc.
     */
    fun onReadsWithEmotionChanged(enabled: Boolean) {
        stopActivePreview()
        _uiState.update { it.copy(readsWithEmotion = enabled) }
        saveSettings()
    }

    /**
     * Nghe thử đoạn hội thoại mẫu bằng giọng người dẫn và giọng lời thoại đang chọn, theo đúng quy tắc lúc nghe sách.
     * Không làm gì khi giọng đang chọn không phải VieNeu hoặc model chưa tải.
     */
    fun testDialogueVoices() {
        val state = _uiState.value
        val voiceId = state.selectedVoiceId?.takeIf { state.isAiVoice } ?: return
        val parts = dialogueSampleParts(state)
        if (TtsSettings.isVieNeuTurboVoiceId(voiceId)) {
            if (state.isVieNeuTurboAvailable && isVieNeuTurboReady()) playVieNeuTurboPreview(voiceId, parts)
        } else if (TtsSettings.isVieNeuVoiceId(voiceId)) {
            if (state.isVieNeuSupported && state.isVieNeuModelReady) playVieNeuPreview(voiceId, parts)
        }
    }

    /**
     * Nghe thử một câu thoại bằng một giọng mà không chọn giọng đó; đang nghe đúng giọng đó thì dừng.
     *
     * @param owner Loại lời thoại: [VoicePreview.DIALOGUE] hoặc [VoicePreview.FEMALE_DIALOGUE].
     * @param voiceId Giọng cần nghe; `null` là giọng loại đó dùng khi chưa chọn riêng.
     */
    fun toggleDialogueVoicePreview(owner: String, voiceId: String?) {
        val state = _uiState.value
        if (state.dialoguePreview.statusOf(owner, voiceId) != VoicePreviewStatus.IDLE) {
            stopActivePreview()
            return
        }
        val narrator = TtsSettings(isAiVoice = state.isAiVoice, voiceId = state.selectedVoiceId)
        val fallback = state.dialogueVoiceId.takeIf { owner == VoicePreview.FEMALE_DIALOGUE }
        val spokenVoiceId = narrator.withDialogueVoice(voiceId, fallback).voiceId ?: return
        val parts = listOf(TtsSpeechPart(resolveString(R.string.audio_dialogue_line_sample, emptyArray())))
        val preview = VoicePreview(owner, voiceId)
        if (TtsSettings.isVieNeuTurboVoiceId(spokenVoiceId)) {
            if (state.isVieNeuTurboAvailable && isVieNeuTurboReady()) playVieNeuTurboPreview(spokenVoiceId, parts, preview)
        } else if (TtsSettings.isVieNeuVoiceId(spokenVoiceId)) {
            if (state.isVieNeuSupported && state.isVieNeuModelReady) playVieNeuPreview(spokenVoiceId, parts, preview)
        }
    }

    /** Dừng nghe thử riêng một giọng lời thoại; đang nghe thử thứ khác thì để yên. */
    fun stopDialogueVoicePreview() {
        if (_uiState.value.dialoguePreview != null) stopActivePreview()
    }

    /**
     * Báo lần nghe thử một giọng đã có tiếng.
     *
     * @param session Số của lần nghe thử; lần cũ bị bỏ qua.
     */
    private fun markPreviewStarted(session: Long) =
        updatePreview(session) { it.copy(dialoguePreview = it.dialoguePreview?.copy(isLoading = false)) }

    /**
     * Ghi trạng thái thay cho một lần nghe thử, gọi được từ luồng nền. Việc kiểm tra và ghi cùng chạy trên main thread
     * nên không lần nghe thử nào chen vào giữa; lần đã dừng hoặc bị thay thì không ghi gì.
     *
     * @param session Số của lần nghe thử.
     * @param transform Phép sửa trạng thái.
     */
    private fun updatePreview(session: Long, transform: (AudioSettingsUiState) -> AudioSettingsUiState) {
        viewModelScope.launch { if (session == previewSession) _uiState.update(transform) }
    }

    /**
     * Chia đoạn hội thoại mẫu thành các phần có giọng như `TtsService` làm với chữ trong sách.
     *
     * @param state Lựa chọn giọng đang hiển thị.
     * @return Các phần theo thứ tự đọc; phần không có giọng riêng dùng giọng người dẫn.
     */
    private fun dialogueSampleParts(state: AudioSettingsUiState): List<TtsSpeechPart> {
        val settings = TtsSettings(
            isAiVoice = state.isAiVoice,
            voiceId = state.selectedVoiceId,
            dialogueVoiceId = state.dialogueVoiceId,
            femaleDialogueVoiceId = state.femaleDialogueVoiceId,
            readsWithEmotion = state.readsWithEmotion,
        )
        val paragraphs = resolveString(R.string.audio_dialogue_preview_sample, emptyArray())
            .lines()
            .filter { it.isNotBlank() }
            .mapIndexed { index, line ->
                TtsSentenceSegmenter.segment(listOf(TtsChunk(id = index, paragraphIndex = index, text = line)))
                    .map { it.text }
            }
        return paragraphs.flatMapIndexed { paragraph, sentences ->
            sentences.indices.flatMap { index ->
                SpeechPlanner.plan(sentences, index, paragraphs.getOrElse(paragraph - 1) { emptyList() }, settings)
                    .ifEmpty { listOf(TtsSpeechPart(sentences[index])) }
            }
        }
    }

    /**
     * Cập nhật tốc độ đọc và lưu xuống bộ nhớ cài đặt.
     *
     * @param speed Tốc độ đọc trong khoảng `0.5f..2.0f`.
     */
    fun onSpeedChanged(speed: Float) {
        _uiState.value = _uiState.value.copy(speechSpeed = speed.coerceIn(0.5f, 2.0f))
        applyNativeSettings()
        saveSettings()
    }

    /**
     * Cập nhật cao độ cho giọng hệ thống (không áp dụng cho giọng AI neural).
     *
     * @param pitch Cao độ trong khoảng `0.5f..1.5f`.
     */
    fun onPitchChanged(pitch: Float) {
        if (_uiState.value.isAiVoice) return
        _uiState.value = _uiState.value.copy(speechPitch = pitch.coerceIn(0.5f, 1.5f))
        applyNativeSettings()
        saveSettings()
    }

    /**
     * Áp dụng nhanh một preset cấu hình cho VieNeu-TTS v3-Nano (`Nhanh`/`Cân bằng`/`Siêu tốc`/`Tuỳ chỉnh`).
     *
     * @param preset Mức cấu hình cần chọn.
     */
    fun onVieNeuPresetSelected(preset: VieNeuQualityPreset) {
        val current = _uiState.value
        val (steps, cfg, sway) = TtsSettings.resolveVieNeuParamsForPreset(
            preset = preset,
            currentSteps = current.vieNeuSteps,
            currentCfg = current.vieNeuCfg,
            currentSway = current.vieNeuSway,
        )
        _uiState.value = current.copy(
            vieNeuPreset = preset,
            vieNeuSteps = steps,
            vieNeuCfg = cfg,
            vieNeuSway = sway,
        )
        saveSettings()
    }

    /**
     * Cập nhật số bước Euler cho VieNeu-TTS v3-Nano và tự chuyển preset sang [VieNeuQualityPreset.CUSTOM] nếu lệch chuẩn.
     *
     * @param steps Số bước Euler (`4..24`).
     */
    fun onVieNeuStepsChanged(steps: Int) {
        val clamped = steps.coerceIn(TtsSettings.MIN_VIENEU_STEPS, TtsSettings.MAX_VIENEU_STEPS)
        val current = _uiState.value
        _uiState.value = current.copy(
            vieNeuSteps = clamped,
            vieNeuPreset = VieNeuQualityPreset.matchingPreset(clamped, current.vieNeuCfg, current.vieNeuSway),
        )
        saveSettings()
    }

    /**
     * Cập nhật hệ số Classifier-Free Guidance (CFG) cho VieNeu-TTS v3-Nano.
     *
     * @param cfg Hệ số CFG (`0.0f..5.0f`).
     */
    fun onVieNeuCfgChanged(cfg: Float) {
        val rounded = ((cfg * 10f).roundToInt() / 10f)
            .coerceIn(TtsSettings.MIN_VIENEU_CFG, TtsSettings.MAX_VIENEU_CFG)
        val current = _uiState.value
        _uiState.value = current.copy(
            vieNeuCfg = rounded,
            vieNeuPreset = VieNeuQualityPreset.matchingPreset(current.vieNeuSteps, rounded, current.vieNeuSway),
        )
        saveSettings()
    }

    /**
     * Cập nhật hệ số dịch lịch bước thời gian `sway` cho VieNeu-TTS v3-Nano.
     *
     * @param sway Giá trị `sway` trong khoảng `-1.0f..0.0f`.
     */
    fun onVieNeuSwayChanged(sway: Float) {
        val rounded = ((sway * 10f).roundToInt() / 10f)
            .coerceIn(TtsSettings.MIN_VIENEU_SWAY, TtsSettings.MAX_VIENEU_SWAY)
        val current = _uiState.value
        _uiState.value = current.copy(
            vieNeuSway = rounded,
            vieNeuPreset = VieNeuQualityPreset.matchingPreset(current.vieNeuSteps, current.vieNeuCfg, rounded),
        )
        saveSettings()
    }

    /**
     * Cập nhật số luồng CPU ONNX Runtime (`2` hoặc `4` luồng) cho VieNeu-TTS v3-Nano.
     *
     * @param threads Số luồng mong muốn (`2` hoặc `4`).
     */
    fun onVieNeuThreadsSelected(threads: Int) {
        val normalized = if (threads <= 2) 2 else 4
        _uiState.value = _uiState.value.copy(vieNeuThreads = normalized)
        saveSettings()
    }

    /**
     * Khôi phục cấu hình VieNeu-TTS v3-Nano về mức tối ưu mặc định (`FAST`: 8 bước, CFG 3.0, Sway -1.0, 4 luồng).
     */
    fun resetVieNeuDefaults() {
        _uiState.value = _uiState.value.copy(
            vieNeuPreset = VieNeuQualityPreset.FAST,
            vieNeuSteps = TtsSettings.DEFAULT_VIENEU_STEPS,
            vieNeuCfg = TtsSettings.DEFAULT_VIENEU_CFG,
            vieNeuSway = TtsSettings.DEFAULT_VIENEU_SWAY,
            vieNeuThreads = TtsSettings.DEFAULT_VIENEU_THREADS,
        )
        saveSettings()
    }

    /**
     * Bắt đầu hoặc tiếp tục tải trọn gói model dùng chung VieNeu v3-Nano (~345 MB) cho tất cả 11 giọng.
     */
    fun downloadVieNeuPackage() {
        vieNeuDownloadCoordinator.startDownload()
    }

    /**
     * Tạm dừng tải gói VieNeu v3-Nano, giữ lại các phần `.tmp` để lần sau resume tiếp.
     */
    fun cancelVieNeuDownload() {
        vieNeuDownloadCoordinator.cancelDownload()
    }

    /**
     * Xoá toàn bộ file model VieNeu v3-Nano khỏi bộ nhớ máy để giải phóng dung lượng.
     */
    fun clearVieNeuModel() {
        stopActivePreview()
        vieNeuDownloadCoordinator.clearModel()
        val stored = preferencesManager.getSettings()
        if (stored.isAiVoice && TtsSettings.isVieNeuVoiceId(stored.voiceId)) {
            preferencesManager.saveSettings(
                stored.copy(isAiVoice = false, voiceId = null),
            )
        }
        viewModelScope.launch {
            vieNeuRuntimeManager.unload()
        }
    }

    /** Bắt đầu hoặc tiếp tục tải gói VieNeu Turbo (dùng chung cho mọi giọng Turbo). */
    fun downloadVieNeuTurboPackage() {
        vieNeuTurboDownloadCoordinator?.startDownload()
    }

    /** Tạm dừng tải gói VieNeu Turbo, giữ file `.tmp` để tải tiếp lần sau. */
    fun cancelVieNeuTurboDownload() {
        vieNeuTurboDownloadCoordinator?.cancelDownload()
    }

    /** Xoá gói VieNeu Turbo khỏi máy; nếu đang dùng giọng Turbo thì chuyển về giọng hệ thống. */
    fun clearVieNeuTurboModel() {
        stopActivePreview()
        vieNeuTurboDownloadCoordinator?.clearModel()
        val stored = preferencesManager.getSettings()
        if (stored.isAiVoice && TtsSettings.isVieNeuTurboVoiceId(stored.voiceId)) {
            preferencesManager.saveSettings(stored.copy(isAiVoice = false, voiceId = null))
        }
        viewModelScope.launch { vieNeuTurboRuntimeManager?.unload() }
    }

    fun requestBubbleEnable(): Boolean {
        return bubblePreferencesManager.setPendingEnable(true)
    }

    fun onBubbleOverlayPermissionChecked(isGranted: Boolean): Boolean {
        val preferences = bubblePreferencesManager.getPreferences()
        return when {
            preferences.pendingEnable -> {
                val saved = bubblePreferencesManager.setEnabled(isGranted)
                isGranted && saved
            }
            preferences.enabled && !isGranted -> {
                bubblePreferencesManager.setEnabled(false)
                false
            }
            else -> false
        }
    }

    fun setBubblePowerMode(mode: TtsBubblePowerMode) {
        bubblePreferencesManager.setPowerMode(mode)
    }

    /**
     * Chọn nút trước/sau ngoài app chuyển theo chương hay theo câu; có hiệu lực ngay cả khi đang nghe.
     *
     * @param skipsChapter `true` để chuyển cả chương.
     */
    fun setMediaButtonsSkipChapter(skipsChapter: Boolean) {
        preferencesManager.mediaButtonsSkipChapter = skipsChapter
        _uiState.value = _uiState.value.copy(mediaButtonsSkipChapter = skipsChapter)
    }

    /**
     * Chọn nút sau trên tai nghe có lưu câu đang nghe hay không; có hiệu lực ngay cả khi đang nghe.
     *
     * @param marksPlace `true` để lưu câu đang nghe.
     */
    fun setHeadsetNextMarksPlace(marksPlace: Boolean) {
        preferencesManager.headsetNextMarksPlace = marksPlace
        _uiState.value = _uiState.value.copy(headsetNextMarksPlace = marksPlace)
    }

    /**
     * Bật hoặc tắt việc đọc lại vài câu khi nghe tiếp sau một lúc nghỉ.
     *
     * @param rewinds `true` để đọc lại vài câu.
     */
    fun setRewindsAfterBreak(rewinds: Boolean) {
        preferencesManager.rewindsAfterBreak = rewinds
        _uiState.value = _uiState.value.copy(rewindsAfterBreak = rewinds)
    }

    /**
     * Chọn giọng đọc có nhỏ dần trước khi hẹn giờ dừng không.
     *
     * @param fades `true` để nhỏ dần trong nửa phút cuối.
     */
    fun setFadesBeforeSleep(fades: Boolean) {
        preferencesManager.fadesBeforeSleep = fades
        _uiState.value = _uiState.value.copy(fadesBeforeSleep = fades)
    }

    fun disableBubble() {
        bubblePreferencesManager.setEnabled(false)
    }

    /**
     * Tải model giọng đọc Sherpa VITS đơn lẻ đang được chọn (~60.6 MB).
     */
    fun downloadCurrentVoice() {
        val model = TtsVoiceCatalog.find(_uiState.value.selectedVoiceId)
        if (model == null) {
            _uiState.value = _uiState.value.copy(
                downloadError = resolveString(R.string.audio_sherpa_voice_fallback, emptyArray()),
            )
            return
        }
        logDebug("downloadCurrentVoice starting for '${model.id}' (${model.displayName})")
        _uiState.value = _uiState.value.copy(
            isDownloading = true,
            downloadProgress = 0f,
            downloadError = null,
        )

        viewModelScope.launch {
            try {
                val success = voiceModelDownloader.downloadModel(
                    modelName = model.id,
                    onnxUrl = TtsVoiceCatalog.modelUrl(model),
                    tokensUrl = TtsVoiceCatalog.TOKENS_URL,
                    onProgress = { progress ->
                        _uiState.value = _uiState.value.copy(downloadProgress = progress)
                    },
                )
                if (success) {
                    _uiState.value = _uiState.value.copy(isDownloading = false)
                    refreshAiVoices()
                    saveSettings()
                } else {
                    _uiState.value = _uiState.value.copy(
                        isDownloading = false,
                        downloadError = resolveString(R.string.audio_ai_download_failed, arrayOf(model.displayName)),
                    )
                }
            } catch (error: Throwable) {
                logError("Exception during downloadCurrentVoice", error)
                _uiState.value = _uiState.value.copy(
                    isDownloading = false,
                    downloadError = resolveString(R.string.audio_ai_download_failed, arrayOf(model.displayName)),
                )
            }
        }
    }

    fun checkDownloadComplete() = refreshAiVoices()

    /**
     * Dừng ngay đoạn nghe thử đang phát (nếu có) và đưa trạng thái [AudioSettingsUiState.isPlaying] về `false`.
     */
    fun stopActivePreview() {
        previewSession++
        previewJob?.cancel()
        previewJob = null
        vieNeuPcmPlayer.pauseAndFlush()
        vieNeuTurboPcmPlayer?.pauseAndFlush()
        ttsEngine.stop()
        if (_uiState.value.isPlaying) {
            _uiState.update { it.copy(isPlaying = false, dialoguePreview = null) }
        }
    }

    /**
     * Nghe thử giọng AI đang chọn (tự động điều phối sang VieNeu v3-Nano hoặc Sherpa VITS).
     *
     * @param sampleText Câu mẫu cần đọc thử (mặc định là câu mẫu chung trong `strings.xml`).
     */
    fun testVoice(sampleText: String = resolveString(R.string.tts_preview_sample_text, emptyArray())) {
        val state = _uiState.value
        val voiceId = state.selectedVoiceId ?: return
        if (TtsSettings.isVieNeuTurboVoiceId(voiceId)) {
            if (!state.isVieNeuTurboAvailable || !isVieNeuTurboReady()) return
            playVieNeuTurboPreview(voiceId, listOf(TtsSpeechPart(sampleText)))
            return
        }
        if (TtsSettings.isVieNeuVoiceId(voiceId)) {
            if (!state.isVieNeuSupported || !state.isVieNeuModelReady) return
            playVieNeuPreview(voiceId, listOf(TtsSpeechPart(sampleText)))
            return
        }

        if (!state.isModelDownloaded) return
        stopActivePreview()
        val session = previewSession
        _uiState.update { it.copy(isPlaying = true, downloadError = null) }
        previewJob = viewModelScope.launch {
            try {
                if (!voiceModelDownloader.isEspeakDataReady()) {
                    voiceModelDownloader.downloadEspeakNgDataIfNeeded()
                }
                ttsEngine.initialize(
                    onnxPath = voiceModelDownloader.getModelPath(voiceId),
                    tokensPath = voiceModelDownloader.getTokensPath(voiceId),
                    dataDirPath = voiceModelDownloader.getEspeakDataDir(),
                )
                ttsEngine.speak(
                    text = sampleText,
                    speed = _uiState.value.speechSpeed,
                )
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                logError("testVoice Sherpa failed", error)
                val detail = error.localizedMessage ?: error.javaClass.simpleName
                updatePreview(session) {
                    it.copy(downloadError = resolveString(R.string.audio_vieneu_preview_error, arrayOf(detail)))
                }
            } finally {
                updatePreview(session) { it.copy(isPlaying = false) }
            }
        }
    }

    /**
     * Chạy nghe thử trực tiếp bằng `VieNeuRuntimeManager` theo đúng cấu hình `steps/cfg/sway/threads` đang hiển thị.
     *
     * @param voiceId Mã giọng preset VieNeu (`"vieneu:..."`).
     * @param parts Các phần cần tổng hợp và phát qua [vieNeuPcmPlayer]; phần không có giọng riêng dùng [voiceId].
     * @param preview Giọng lời thoại đang được nghe riêng, `null` khi nghe thử kiểu khác.
     */
    private fun playVieNeuPreview(voiceId: String, parts: List<TtsSpeechPart>, preview: VoicePreview? = null) {
        stopActivePreview()
        val session = previewSession
        val snapshot = _uiState.value
        _uiState.update { it.copy(isPlaying = true, dialoguePreview = preview, vieNeuDownloadError = null) }
        previewJob = viewModelScope.launch(previewAudioDispatcher) {
            previewAudioLock.withLock {
                try {
                    val prepared = preparePreviewChunks(voiceId, parts) {
                        vieNeuRuntimeManager.prepareChunks(text = it, threads = snapshot.vieNeuThreads)
                    }
                    if (prepared.isEmpty()) return@withLock
                    val chunks = prepared.map { it.first }
                    val voices = prepared.map { it.second }.distinct()
                        .associateWith { vieNeuRuntimeManager.resolveVoice(it) }
                    val wavParts = ArrayList<FloatArray>(chunks.size)
                    for ((chunk, chunkVoiceId) in prepared) {
                        if (!isActive) throw CancellationException()
                        wavParts += vieNeuRuntimeManager.synthesizeChunk(
                            phonemes = chunk.phonemes,
                            voice = voices.getValue(chunkVoiceId),
                            steps = snapshot.vieNeuSteps,
                            cfg = snapshot.vieNeuCfg,
                            sway = snapshot.vieNeuSway,
                            speed = snapshot.speechSpeed,
                            threads = snapshot.vieNeuThreads,
                            isCancelled = { !isActive },
                        )
                    }
                    val combined = stitchPreviewAudio(chunks, wavParts)
                    if (isActive && combined.isNotEmpty()) {
                        markPreviewStarted(session)
                        vieNeuPcmPlayer.playOneShot(combined) { !isActive }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Throwable) {
                    logError("testVoice VieNeu failed", error)
                    val detail = error.localizedMessage ?: error.javaClass.simpleName
                    updatePreview(session) {
                        it.copy(vieNeuDownloadError = resolveString(R.string.audio_vieneu_preview_error, arrayOf(detail)))
                    }
                } finally {
                    updatePreview(session) { it.copy(isPlaying = false, dialoguePreview = null) }
                }
            }
        }
    }

    /**
     * Nghe thử giọng VieNeu Turbo: tổng hợp streaming và phát từng mảnh PCM 48 kHz ngay khi có.
     *
     * @param voiceId Mã giọng Turbo (`"vieneu-turbo:..."`).
     * @param parts Các phần cần đọc; phần không có giọng riêng dùng [voiceId].
     * @param preview Giọng lời thoại đang được nghe riêng, `null` khi nghe thử kiểu khác.
     */
    private fun playVieNeuTurboPreview(voiceId: String, parts: List<TtsSpeechPart>, preview: VoicePreview? = null) {
        val runtime = vieNeuTurboRuntimeManager ?: return
        val player = vieNeuTurboPcmPlayer ?: return
        stopActivePreview()
        val session = previewSession
        val snapshot = _uiState.value
        _uiState.update { it.copy(isPlaying = true, dialoguePreview = preview, vieNeuTurboDownloadError = null) }
        previewJob = viewModelScope.launch(previewAudioDispatcher) {
            previewAudioLock.withLock {
                try {
                    val prepared = preparePreviewChunks(voiceId, parts) {
                        runtime.prepareChunks(text = it, threads = snapshot.vieNeuThreads)
                    }
                    if (prepared.isEmpty()) return@withLock
                    val voices = prepared.map { it.second }.distinct().associateWith { runtime.resolveVoice(it) }
                    val isCancelled = { !isActive }
                    player.setPlaybackSpeed(snapshot.speechSpeed)
                    // Bấm dừng lúc còn nạp giọng thì không mở track, để sách đang nghe không bị ngắt.
                    if (!isActive) throw CancellationException()
                    try {
                        val epoch = player.ensureStarted()
                        var lastFrame = 0L
                        var previous: FloatArray? = null
                        for ((chunk, chunkVoiceId) in prepared) {
                            if (!isActive) throw CancellationException()
                            var firstPiece = true
                            val voice = voices.getValue(chunkVoiceId)
                            runtime.synthesizeChunk(chunk.phonemes, voice, VieNeuTurboParams(), snapshot.vieNeuThreads, isCancelled) { pcm ->
                                if (pcm.isEmpty()) return@synthesizeChunk
                                if (previous == null) markPreviewStarted(session)
                                val prev = previous
                                if (firstPiece && prev != null) {
                                    val pause = VieNeuNanoEngine.computePausePadSamples(prev, pcm, chunk.gapBefore, VieNeuTurboEngine.SAMPLE_RATE)
                                    if (pause > 0) player.writeSilence(pause, epoch, isCancelled)
                                }
                                firstPiece = false
                                val end = player.writeSamples(pcm, epoch, isCancelled)
                                if (end >= 0L) lastFrame = end
                                previous = pcm
                            }
                        }
                        if (isActive) player.awaitFramePlayed(targetFrame = lastFrame, expectedEpoch = epoch, isCancelled = isCancelled)
                    } finally {
                        // Kể cả khi lỗi hoặc bị dừng đúng lúc mở track: còn track là còn giữ audio focus và sách kẹt tạm dừng.
                        player.pauseAndFlush()
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Throwable) {
                    logError("testVoice VieNeu Turbo failed", error)
                    val detail = error.localizedMessage ?: error.javaClass.simpleName
                    updatePreview(session) {
                        it.copy(vieNeuTurboDownloadError = resolveString(R.string.audio_vieneu_preview_error, arrayOf(detail)))
                    }
                } finally {
                    updatePreview(session) { it.copy(isPlaying = false, dialoguePreview = null) }
                }
            }
        }
    }

    /**
     * Tách các phần nghe thử thành chunk con kèm giọng; phần thứ hai trở đi nghỉ như giữa hai câu.
     *
     * @param voiceId Giọng người dẫn.
     * @param parts Các phần theo thứ tự đọc.
     * @param prepare Hàm tách và chuyển âm vị của runtime đang nghe thử.
     * @return Các cặp chunk con và mã giọng.
     */
    private suspend fun preparePreviewChunks(
        voiceId: String,
        parts: List<TtsSpeechPart>,
        prepare: suspend (String) -> List<PreparedChunk>,
    ): List<Pair<PreparedChunk, String>> {
        val result = ArrayList<Pair<PreparedChunk, String>>()
        parts.forEach { part ->
            prepare(part.text).filter { it.phonemes.isNotBlank() }.forEachIndexed { index, chunk ->
                val startsNewPart = index == 0 && result.isNotEmpty() && chunk.gapBefore == ChunkGap.FIRST
                val adjusted = if (startsNewPart) chunk.copy(gapBefore = ChunkGap.SENTENCE) else chunk
                result += adjusted to (part.voiceId ?: voiceId)
            }
        }
        return result
    }

    /**
     * Nối các chunk âm thanh preview kèm khoảng nghỉ chuẩn theo ranh giới câu/đoạn.
     *
     * @param chunks Danh sách chunk đã chuẩn hoá với metadata ranh giới [ChunkGap].
     * @param wavParts Mảng waveform float32 tương ứng từng chunk.
     * @return Mảng waveform hợp nhất để phát một lần liên tục.
     */
    private fun stitchPreviewAudio(chunks: List<PreparedChunk>, wavParts: List<FloatArray>): FloatArray {
        if (wavParts.isEmpty()) return FloatArray(0)
        if (wavParts.size == 1) return wavParts.first()

        val pads = IntArray(wavParts.size)
        var totalSize = wavParts[0].size
        for (i in 1 until wavParts.size) {
            val pad = VieNeuNanoEngine.computePausePadSamples(
                prevWav = wavParts[i - 1],
                nextWav = wavParts[i],
                gap = chunks[i].gapBefore,
            )
            pads[i] = pad
            totalSize += pad + wavParts[i].size
        }

        val combined = FloatArray(totalSize)
        var offset = 0
        wavParts[0].copyInto(combined, destinationOffset = offset)
        offset += wavParts[0].size
        for (i in 1 until wavParts.size) {
            offset += pads[i]
            wavParts[i].copyInto(combined, destinationOffset = offset)
            offset += wavParts[i].size
        }
        return combined
    }

    fun testSystemVoice() {
        if (!_uiState.value.isSystemTtsReady) return
        applyNativeSettings()
        val sampleRes = if (_uiState.value.language == "en") {
            R.string.tts_preview_sample_text_en
        } else {
            R.string.tts_preview_sample_text
        }
        val text = resolveString(sampleRes, emptyArray())
        nativeTtsEngine.speak(
            chunk = TtsChunk(
                id = Int.MAX_VALUE,
                paragraphIndex = 0,
                text = text,
            ),
            onChunkStart = {},
            onChunkDone = {},
        )
    }

    /**
     * Trả về giọng mặc định phù hợp khi chuyển qua backend [backend].
     *
     * @param backend Backend AI vừa được chọn.
     * @return ID giọng phù hợp hoặc giữ nguyên giọng hiện tại nếu cùng backend.
     */
    private fun defaultVoiceForBackend(backend: AiTtsBackend): String? {
        val current = _uiState.value.selectedVoiceId
        return when (backend) {
            AiTtsBackend.VIENEU_TURBO -> {
                TtsVoiceCatalog.findVieNeuTurbo(current)?.id ?: TtsVoiceCatalog.DEFAULT_VIENEU_TURBO_VOICE_ID
            }
            AiTtsBackend.VIENEU_NANO -> {
                TtsVoiceCatalog.findVieNeu(current)?.id ?: TtsVoiceCatalog.DEFAULT_VIENEU_VOICE_ID
            }
            AiTtsBackend.SHERPA_VITS -> {
                TtsVoiceCatalog.find(current)?.id
                    ?: _uiState.value.aiVoices
                        .firstOrNull { it.backend == AiTtsBackend.SHERPA_VITS && it.isDownloaded }
                        ?.id
            }
        }
    }

    /**
     * Xác định [AiTtsBackend] hợp lệ tương ứng với một [voiceId] hoặc trả về [fallback].
     */
    private fun resolveBackendForVoice(voiceId: String?, fallback: AiTtsBackend): AiTtsBackend {
        val found = TtsVoiceCatalog.findBackend(voiceId) ?: return fallback
        return when {
            found == AiTtsBackend.VIENEU_NANO && !supportsVieNeu -> AiTtsBackend.SHERPA_VITS
            found == AiTtsBackend.VIENEU_TURBO && !supportsVieNeuTurbo -> AiTtsBackend.SHERPA_VITS
            else -> found
        }
    }

    /**
     * Chuẩn hoá [voiceId] thành ID hợp lệ trong một trong hai catalog AI (có kiểm tra hỗ trợ ABI).
     *
     * @param voiceId Mã giọng đọc cần kiểm tra.
     * @return Mã giọng hợp lệ trong catalog hoặc `null`.
     */
    private fun resolveValidAiVoiceId(voiceId: String?): String? {
        if (TtsSettings.isVieNeuTurboVoiceId(voiceId)) {
            return TtsVoiceCatalog.findVieNeuTurbo(voiceId)?.id?.takeIf { supportsVieNeuTurbo }
        }
        TtsVoiceCatalog.findVieNeu(voiceId)?.let { info ->
            return if (supportsVieNeu) info.id else null
        }
        return TtsVoiceCatalog.find(voiceId)?.id
    }

    /**
     * Kiểm tra [voiceId] có phải là giọng AI hợp lệ, được thiết bị hỗ trợ và đã tải sẵn model trên máy hay không.
     *
     * @param voiceId Mã giọng đọc cần kiểm tra trước khi lưu vào [TtsPreferencesManager].
     * @return Mã giọng chuẩn hoá nếu có thể phát ngay, hoặc `null` nếu model chưa được tải.
     */
    private fun resolvePlayableAiVoiceId(voiceId: String?): String? {
        if (TtsSettings.isVieNeuTurboVoiceId(voiceId)) {
            return TtsVoiceCatalog.findVieNeuTurbo(voiceId)?.id?.takeIf { isVieNeuTurboReady() }
        }
        TtsVoiceCatalog.findVieNeu(voiceId)?.let { info ->
            if (!supportsVieNeu) return null
            val isVieNeuReady = vieNeuDownloadCoordinator.state.value.isReady || vieNeuRuntimeManager.isModelReady()
            return info.id.takeIf { isVieNeuReady }
        }
        return TtsVoiceCatalog.find(voiceId)?.id?.takeIf { voiceModelDownloader.isModelDownloaded(it) }
    }

    override fun onCleared() {
        logDebug("onCleared: releasing AudioSettings preview resources")
        previewJob?.cancel()
        vieNeuPcmPlayer.close()
        vieNeuTurboPcmPlayer?.close()
        ttsEngine.release()
        nativeTtsEngine.shutdown()
        super.onCleared()
    }
}
