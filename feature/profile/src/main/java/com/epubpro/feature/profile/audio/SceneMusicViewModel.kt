package com.epubpro.feature.profile.audio

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.epubpro.core.storage.SceneMusicStore
import com.epubpro.domain.model.SceneMood
import com.epubpro.domain.model.SceneMusicSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Cài đặt nhạc nền theo cảnh. `TtsService` theo dõi cùng kho nên thay đổi áp dụng ngay khi đang nghe.
 *
 * @param store Kho cài đặt nhạc nền.
 */
@HiltViewModel
class SceneMusicViewModel @Inject constructor(private val store: SceneMusicStore) : ViewModel() {

    /** Cài đặt hiện tại. */
    val settings: StateFlow<SceneMusicSettings> = store.settings

    /**
     * Bật hoặc tắt nhạc nền.
     *
     * @param enabled `true` để bật.
     */
    fun setEnabled(enabled: Boolean) = store.setEnabled(enabled)

    /**
     * Đổi âm lượng nhạc.
     *
     * @param percent Từ 0 đến 100.
     */
    fun setVolume(percent: Int) = store.setVolume(percent)

    /**
     * Gán file vừa chọn cho một loại cảnh.
     *
     * @param mood Loại cảnh.
     * @param uri Địa chỉ file.
     */
    fun setTrack(mood: SceneMood, uri: String) {
        viewModelScope.launch { store.setTrack(mood, uri) }
    }

    /**
     * Bỏ nhạc của một loại cảnh.
     *
     * @param mood Loại cảnh.
     */
    fun removeTrack(mood: SceneMood) = store.removeTrack(mood)
}
