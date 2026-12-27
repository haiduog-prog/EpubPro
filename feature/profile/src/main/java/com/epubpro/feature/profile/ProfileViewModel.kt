package com.epubpro.feature.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.epubpro.core.security.AppLockManager
import com.epubpro.core.storage.ReaderPreferencesManager
import com.epubpro.core.storage.ServerPreferencesManager
import com.epubpro.core.storage.TtsPreferencesManager
import com.epubpro.core.storage.backup.LibraryAutoBackup
import com.epubpro.core.storage.backup.LibraryBackupManager
import com.epubpro.core.storage.update.AppUpdateManager
import com.epubpro.core.storage.update.AppUpdateState
import com.epubpro.core.storage.update.hasUpdate
import com.epubpro.domain.model.AppAccentTheme
import com.epubpro.domain.model.AppThemeMode
import com.epubpro.domain.model.AuthState
import com.epubpro.domain.model.ReaderSettings
import com.epubpro.domain.model.TtsSettings
import com.epubpro.domain.repository.AuthRepository
import com.epubpro.domain.repository.LibrarySyncCoordinator
import com.epubpro.domain.repository.OnlineNovelRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * ViewModel phụ trách cung cấp dữ liệu cấu hình và trạng thái tài khoản cho màn hình Cá nhân.
 *
 * @param serverPreferencesManager Trình quản lý cấu hình kết nối máy chủ.
 * @param onlineNovelRepository Repository kho truyện trực tuyến.
 * @param readerPreferencesManager Trình quản lý cài đặt đọc sách.
 * @param authRepository Repository quản lý trạng thái xác thực và phiên đăng nhập.
 * @param appLockManager Bộ điều phối khoá ứng dụng.
 * @param libraryBackupManager Bộ sao lưu và khôi phục thư viện.
 * @param libraryAutoBackup Bộ tự sao lưu hằng tuần.
 * @param ttsPreferencesManager Trình quản lý cài đặt đọc thành tiếng.
 * @param appUpdateManager Trạng thái cập nhật ứng dụng.
 * @param librarySync Bộ đồng bộ dữ liệu riêng giữa các máy.
 */
@HiltViewModel
class ProfileViewModel @Inject constructor(
    val serverPreferencesManager: ServerPreferencesManager,
    val onlineNovelRepository: OnlineNovelRepository,
    val readerPreferencesManager: ReaderPreferencesManager,
    private val authRepository: AuthRepository,
    val appLockManager: AppLockManager,
    val libraryBackupManager: LibraryBackupManager,
    val libraryAutoBackup: LibraryAutoBackup,
    ttsPreferencesManager: TtsPreferencesManager,
    private val appUpdateManager: AppUpdateManager,
    val librarySync: LibrarySyncCoordinator
) : ViewModel() {

    val readerSettings: StateFlow<ReaderSettings> = readerPreferencesManager.settings

    val ttsSettings: StateFlow<TtsSettings> = ttsPreferencesManager.settingsFlow

    val baseUrl: StateFlow<String> = serverPreferencesManager.baseUrlFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), serverPreferencesManager.getBaseUrl())

    val updateState: StateFlow<AppUpdateState> = appUpdateManager.state

    val authState: StateFlow<AuthState> = authRepository.authState
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AuthState.Loading)

    /**
     * Bật hoặc tắt tính năng tự động mở cuốn sách đang đọc dở khi khởi động ứng dụng.
     *
     * @param enabled true nếu bật tính năng, false nếu tắt.
     */
    fun setAutoResumeLastBook(enabled: Boolean) {
        readerPreferencesManager.setAutoResumeLastBookOnStartup(enabled)
    }

    /**
     * Đổi màu chủ đạo của toàn bộ ứng dụng và áp dụng ngay lập tức.
     *
     * @param accentTheme Chủ đề màu nhấn được chọn.
     */
    fun setAppAccentTheme(accentTheme: AppAccentTheme) {
        readerPreferencesManager.setAppAccentTheme(accentTheme)
    }

    /**
     * Áp dụng màu chủ đạo người dùng tự chọn cho toàn bộ ứng dụng.
     *
     * @param argb Màu gốc dạng ARGB.
     */
    fun setAppCustomAccent(argb: Int) {
        readerPreferencesManager.setAppCustomAccent(argb)
    }

    /**
     * Đổi chế độ hiển thị sáng, tối hoặc theo hệ thống cho toàn bộ ứng dụng.
     *
     * @param themeMode Chế độ hiển thị được chọn.
     */
    fun setAppThemeMode(themeMode: AppThemeMode) {
        readerPreferencesManager.setAppThemeMode(themeMode)
    }

    /** Mở lại hộp thoại nếu đã biết có bản mới, ngược lại hỏi máy chủ. */
    fun onUpdateRowClick() {
        if (updateState.value.hasUpdate) appUpdateManager.showPrompt() else appUpdateManager.checkNow()
    }

    /**
     * Đăng xuất khỏi tài khoản hiện tại và đưa ứng dụng về trạng thái Chưa đăng nhập.
     */
    fun logout() {
        viewModelScope.launch {
            authRepository.logout()
        }
    }
}
