package com.epubpro.feature.profile.storage

import android.content.Context
import android.webkit.WebView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import com.epubpro.core.reader.tts.NowListeningMonitor
import com.epubpro.core.storage.TtsPreferencesManager
import com.epubpro.core.storage.space.ManagedCaches
import com.epubpro.core.storage.space.StorageGroup
import com.epubpro.core.storage.space.StorageInUseException
import com.epubpro.core.storage.space.StorageReport
import com.epubpro.core.storage.space.StorageSpaceManager
import com.epubpro.core.storage.update.AppUpdateManager
import com.epubpro.core.storage.update.AppUpdateState
import com.epubpro.core.tts.VieNeuDownloadCoordinator
import com.epubpro.core.tts.VieNeuDownloadState
import com.epubpro.core.tts.VieNeuRuntimeManager
import com.epubpro.core.tts.VieNeuTurboDownloadCoordinator
import com.epubpro.core.tts.VieNeuTurboRuntimeManager
import com.epubpro.domain.model.TtsSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** Kết quả của lần dọn vừa rồi, để báo cho người dùng. */
sealed interface StorageOutcome {
    /**
     * Đã dọn xong.
     *
     * @property bytes Số byte thật sự được giải phóng.
     */
    data class Freed(val bytes: Long) : StorageOutcome

    /** Phần muốn xóa đang được tải, quét hoặc nghe nên chưa xóa gì. */
    data object InUse : StorageOutcome
}

/**
 * Trạng thái màn Dung lượng.
 *
 * @property report Kết quả đo, `null` khi đang đo lần đầu.
 * @property cacheLimitBytes Giới hạn dữ liệu tạm, `0` là không giới hạn.
 * @property isWorking Đang dọn.
 * @property outcome Kết quả cần báo, `null` khi đã báo.
 */
data class StorageUiState(
    val report: StorageReport? = null,
    val cacheLimitBytes: Long = StorageSpaceManager.DEFAULT_CACHE_LIMIT,
    val isWorking: Boolean = false,
    val outcome: StorageOutcome? = null
)

/** Đo và dọn dung lượng theo lựa chọn của người dùng. */
@HiltViewModel
class StorageViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val space: StorageSpaceManager,
    private val updates: AppUpdateManager,
    listening: NowListeningMonitor,
    private val ttsPreferences: TtsPreferencesManager,
    private val nanoDownloads: VieNeuDownloadCoordinator,
    private val turboDownloads: VieNeuTurboDownloadCoordinator,
    private val nanoRuntime: VieNeuRuntimeManager,
    private val turboRuntime: VieNeuTurboRuntimeManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(StorageUiState(cacheLimitBytes = space.cacheLimitBytes))
    val uiState: StateFlow<StorageUiState> = _uiState.asStateFlow()

    private val nowListening = listening.session.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val managedCaches = object : ManagedCaches {
        @OptIn(ExperimentalCoilApi::class)
        override suspend fun clearImages() {
            context.imageLoader.diskCache?.clear()
        }

        // WebView chỉ dùng được trên main thread và dọn ở nền, không báo lúc xong.
        override suspend fun clearWeb() {
            withContext(Dispatchers.Main) {
                val webView = runCatching { WebView(context) }.getOrNull() ?: return@withContext
                webView.clearCache(true)
                delay(WEB_CLEAR_MS)
                webView.destroy()
            }
        }
    }

    init {
        refresh()
    }

    /** Đo lại dung lượng. */
    fun refresh() {
        viewModelScope.launch { measure() }
    }

    /** Dọn mọi dữ liệu tạm tự tạo lại được. */
    fun clearCache() = work { StorageOutcome.Freed(space.clearCache(managedCaches)) }

    /**
     * Xóa một nhóm người dùng đã chọn riêng.
     *
     * @param group Nhóm cần xóa.
     */
    fun remove(group: StorageGroup) = work {
        try {
            when (group) {
                StorageGroup.VOICE_NANO, StorageGroup.VOICE_TURBO, StorageGroup.VOICE_BASIC -> removeVoices(group)
                StorageGroup.UPDATE -> removeUpdate()
                else -> StorageOutcome.Freed(space.remove(group))
            }
        } catch (_: StorageInUseException) {
            StorageOutcome.InUse
        }
    }

    /**
     * Đổi giới hạn dữ liệu tạm của máy này và áp dụng ngay.
     *
     * @param bytes Số byte tối đa, `0` là không giới hạn.
     */
    fun setCacheLimit(bytes: Long) {
        space.cacheLimitBytes = bytes
        _uiState.update { it.copy(cacheLimitBytes = bytes) }
        viewModelScope.launch {
            if (space.trimCache() > 0L) measure()
        }
    }

    /** Đánh dấu đã báo kết quả. */
    fun consumeOutcome() = _uiState.update { it.copy(outcome = null) }

    /**
     * Gỡ một gói giọng. Giọng đang chọn thuộc gói đó thì chuyển về giọng hệ thống.
     *
     * @param group Gói giọng.
     * @return Kết quả; không gỡ khi đang nghe hoặc gói đang được tải.
     */
    private suspend fun removeVoices(group: StorageGroup): StorageOutcome {
        val downloads = when (group) {
            StorageGroup.VOICE_NANO -> nanoDownloads
            StorageGroup.VOICE_TURBO -> turboDownloads
            else -> null
        }
        if (nowListening.value?.isSpeaking == true || downloads?.state?.value is VieNeuDownloadState.Downloading) {
            return StorageOutcome.InUse
        }
        val settings = ttsPreferences.getSettings()
        if (settings.isAiVoice && groupOf(settings.voiceId) == group) {
            ttsPreferences.saveSettings(settings.copy(isAiVoice = false, voiceId = null))
        }
        if (downloads == null) return StorageOutcome.Freed(space.remove(group))

        val before = space.measure().groups[group] ?: 0L
        if (group == StorageGroup.VOICE_NANO) nanoRuntime.unload() else turboRuntime.unload()
        withContext(Dispatchers.IO) { downloads.clearModel() }
        return StorageOutcome.Freed((before - (space.measure().groups[group] ?: 0L)).coerceAtLeast(0L))
    }

    /**
     * Xóa file cài bản mới, trừ khi đang tải.
     *
     * @return Kết quả.
     */
    private suspend fun removeUpdate(): StorageOutcome {
        if (updates.state.value is AppUpdateState.Downloading) return StorageOutcome.InUse
        val freed = space.remove(StorageGroup.UPDATE)
        // File không còn nên trạng thái "sẵn sàng cài" phải quay về "có bản mới".
        updates.fileToInstall()
        return StorageOutcome.Freed(freed)
    }

    /**
     * Gói giọng chứa một giọng AI.
     *
     * @param voiceId Mã giọng.
     * @return Nhóm dung lượng của gói.
     */
    private fun groupOf(voiceId: String?): StorageGroup = when {
        TtsSettings.isVieNeuVoiceId(voiceId) -> StorageGroup.VOICE_NANO
        TtsSettings.isVieNeuTurboVoiceId(voiceId) -> StorageGroup.VOICE_TURBO
        else -> StorageGroup.VOICE_BASIC
    }

    /**
     * Chạy một việc dọn rồi đo lại; đang có việc khác thì bỏ qua.
     *
     * @param action Việc cần làm.
     */
    private fun work(action: suspend () -> StorageOutcome) {
        if (_uiState.value.isWorking) return
        _uiState.update { it.copy(isWorking = true) }
        viewModelScope.launch {
            try {
                val outcome = action()
                measure()
                _uiState.update { it.copy(outcome = outcome) }
            } finally {
                _uiState.update { it.copy(isWorking = false) }
            }
        }
    }

    /** Đo rồi đưa lên màn hình. */
    private suspend fun measure() {
        val report = space.measure()
        _uiState.update { it.copy(report = report) }
    }

    private companion object {
        /** Thời gian chờ WebView xóa xong file ở nền. */
        const val WEB_CLEAR_MS = 1_500L
    }
}
