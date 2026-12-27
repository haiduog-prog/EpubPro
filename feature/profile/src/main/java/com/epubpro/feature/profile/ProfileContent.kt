package com.epubpro.feature.profile

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.FilterAlt
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.theme.EpubProTheme
import com.epubpro.core.storage.update.AppUpdateState
import com.epubpro.core.storage.update.messageRes
import com.epubpro.domain.model.AuthState
import com.epubpro.domain.model.ReaderSettings
import com.epubpro.domain.model.TtsSettings
import com.epubpro.domain.model.User
import com.epubpro.core.security.R as SecurityR

/**
 * Dữ liệu hiển thị của tab Cá nhân.
 *
 * @property authState Trạng thái đăng nhập.
 * @property readerSettings Cài đặt đọc và giao diện.
 * @property ttsSettings Cài đặt đọc thành tiếng.
 * @property baseUrl Địa chỉ API đang dùng.
 * @property versionName Phiên bản ứng dụng; `null` nếu không đọc được.
 * @property updateState Trạng thái cập nhật ứng dụng.
 */
@Immutable
internal data class ProfileContentState(
    val authState: AuthState,
    val readerSettings: ReaderSettings,
    val ttsSettings: TtsSettings,
    val baseUrl: String,
    val versionName: String?,
    val updateState: AppUpdateState = AppUpdateState.Idle
)

/**
 * Nội dung tab Cá nhân, không phụ thuộc ViewModel để xem trước được.
 *
 * @param state Dữ liệu hiển thị.
 * @param onLoginClick Mở màn đăng nhập.
 * @param onAccountClick Mở thông tin tài khoản.
 * @param onAudioClick Mở cài đặt giọng đọc và âm thanh.
 * @param onReadingDefaultsClick Mở cài đặt mặc định đọc.
 * @param onPageTurnClick Mở điều khiển chuyển trang.
 * @param onAutoResumeChange Bật/tắt mở tiếp truyện đang đọc.
 * @param onAppearanceClick Mở bảng chọn màu và sáng/tối.
 * @param onContentFilterClick Mở lọc nội dung.
 * @param onConvertDictionariesClick Mở từ điển Convert.
 * @param onStorageClick Mở màn dung lượng.
 * @param onServerClick Mở cấu hình máy chủ.
 * @param onUpdateClick Kiểm tra bản mới, hoặc mở lại hộp thoại của bản mới đang chờ.
 * @param onLogoutClick Mở xác nhận đăng xuất.
 * @param appLockSection Nhóm cài đặt bảo mật.
 * @param librarySyncSection Nhóm đồng bộ giữa các máy.
 * @param libraryBackupSection Nhóm sao lưu và khôi phục thư viện.
 */
@Composable
internal fun ProfileContent(
    state: ProfileContentState,
    onLoginClick: () -> Unit,
    onAccountClick: () -> Unit,
    onAudioClick: () -> Unit,
    onReadingDefaultsClick: () -> Unit,
    onPageTurnClick: () -> Unit,
    onAutoResumeChange: (Boolean) -> Unit,
    onAppearanceClick: () -> Unit,
    onContentFilterClick: () -> Unit,
    onConvertDictionariesClick: () -> Unit,
    onStorageClick: () -> Unit,
    onServerClick: () -> Unit,
    onUpdateClick: () -> Unit,
    onLogoutClick: () -> Unit,
    appLockSection: @Composable () -> Unit,
    librarySyncSection: @Composable () -> Unit,
    libraryBackupSection: @Composable () -> Unit
) {
    val reader = state.readerSettings
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(top = 16.dp, bottom = 32.dp)
    ) {
        Text(
            text = stringResource(R.string.profile_title),
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .semantics { heading() }
        )

        ProfileAccountRow(
            authState = state.authState,
            onLoginClick = onLoginClick,
            onAccountClick = onAccountClick
        )
        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))

        ProfileSection(title = stringResource(R.string.profile_section_reading)) {
            ProfileNavRow(
                title = stringResource(R.string.profile_audio_settings_title),
                subtitle = stringResource(
                    R.string.profile_audio_summary_format,
                    voiceLabelText(resolveVoiceLabel(state.ttsSettings)),
                    formatTtsSpeed(state.ttsSettings.speed)
                ),
                icon = Icons.AutoMirrored.Outlined.VolumeUp,
                onClick = onAudioClick
            )
            val fontSize = stringResource(R.string.profile_font_size_format, formatFontSize(reader.fontSizeSp))
            val fontLabelRes = fontFamilyLabelRes(reader.fontFamily)
            val pageMode = stringResource(
                if (reader.isHorizontalPagination) {
                    R.string.reader_horizontal_scroll
                } else {
                    R.string.profile_page_turn_scroll
                }
            )
            ProfileNavRow(
                title = stringResource(R.string.profile_reader_defaults_title),
                subtitle = if (fontLabelRes != null) {
                    stringResource(
                        R.string.profile_reading_summary_format,
                        stringResource(fontLabelRes),
                        fontSize,
                        pageMode
                    )
                } else {
                    stringResource(R.string.profile_reading_summary_no_font_format, fontSize, pageMode)
                },
                icon = Icons.Outlined.TextFields,
                onClick = onReadingDefaultsClick
            )
            ProfileNavRow(
                title = stringResource(R.string.profile_page_turn_gesture_title),
                subtitle = stringResource(R.string.profile_page_turn_gesture_subtitle),
                icon = Icons.Outlined.TouchApp,
                onClick = onPageTurnClick
            )
            ProfileToggleRow(
                title = stringResource(R.string.profile_auto_resume_last_book_title),
                subtitle = stringResource(R.string.profile_auto_resume_last_book_subtitle),
                icon = Icons.AutoMirrored.Outlined.MenuBook,
                checked = reader.autoResumeLastBookOnStartup,
                onCheckedChange = onAutoResumeChange
            )
        }

        ProfileSection(title = stringResource(R.string.profile_appearance_title)) {
            ProfileNavRow(
                title = stringResource(R.string.profile_appearance_row_title),
                subtitle = stringResource(
                    R.string.profile_appearance_summary_format,
                    accentDisplayName(reader.appAccentTheme),
                    themeModeDisplayName(reader.appThemeMode)
                ),
                icon = Icons.Outlined.Palette,
                onClick = onAppearanceClick
            )
        }

        appLockSection()
        librarySyncSection()
        libraryBackupSection()

        ProfileSection(title = stringResource(R.string.profile_section_advanced)) {
            ProfileNavRow(
                title = stringResource(R.string.profile_content_filter_title),
                subtitle = stringResource(R.string.profile_content_filter_subtitle),
                icon = Icons.Outlined.FilterAlt,
                onClick = onContentFilterClick
            )
            ProfileNavRow(
                title = stringResource(R.string.convert_dictionaries_title),
                subtitle = stringResource(R.string.convert_dictionaries_subtitle),
                icon = Icons.Outlined.Translate,
                onClick = onConvertDictionariesClick
            )
            ProfileNavRow(
                title = stringResource(R.string.profile_storage_title),
                subtitle = stringResource(R.string.profile_storage_subtitle),
                icon = Icons.Outlined.Storage,
                onClick = onStorageClick
            )
            ProfileNavRow(
                title = stringResource(R.string.server_settings_title),
                subtitle = extractServerHost(state.baseUrl)
                    ?: stringResource(R.string.server_settings_subtitle),
                icon = Icons.Outlined.Dns,
                onClick = onServerClick
            )
            ProfileNavRow(
                title = stringResource(R.string.app_update_row_title),
                subtitle = updateStateText(state.updateState),
                icon = Icons.Outlined.SystemUpdate,
                onClick = onUpdateClick,
                showChevron = false
            )
        }

        if (state.authState is AuthState.Authenticated) {
            Spacer(modifier = Modifier.height(24.dp))
            ProfileNavRow(
                title = stringResource(R.string.auth_profile_logout_title),
                subtitle = null,
                icon = Icons.AutoMirrored.Outlined.Logout,
                onClick = onLogoutClick,
                isDestructive = true,
                showChevron = false
            )
        }

        state.versionName?.let { version ->
            Text(
                text = stringResource(R.string.profile_footer_version_format, version),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(horizontal = 16.dp)
                    .padding(top = 24.dp)
            )
        }
    }
}

/**
 * Đổi trạng thái cập nhật thành dòng phụ của hàng "Cập nhật ứng dụng".
 *
 * @param state Trạng thái cập nhật.
 * @return Chuỗi từ `strings.xml`.
 */
@Composable
private fun updateStateText(state: AppUpdateState): String = when (state) {
    AppUpdateState.Idle -> stringResource(R.string.app_update_row_idle)
    AppUpdateState.Checking -> stringResource(R.string.app_update_row_checking)
    AppUpdateState.UpToDate -> stringResource(R.string.app_update_row_latest)
    is AppUpdateState.CheckFailed -> stringResource(state.reason.messageRes)
    is AppUpdateState.Available -> stringResource(R.string.app_update_row_available, state.update.versionName)
    is AppUpdateState.Downloading ->
        stringResource(R.string.app_update_row_downloading, state.update.versionName, state.percent)
    is AppUpdateState.Ready -> stringResource(R.string.app_update_row_ready, state.update.versionName)
    is AppUpdateState.DownloadFailed ->
        stringResource(R.string.app_update_row_download_failed, state.update.versionName)
}

/**
 * Đổi [ProfileVoiceLabel] thành chuỗi hiển thị.
 *
 * @param label Giọng đang chọn.
 * @return Tên giọng hoặc chuỗi từ `strings.xml`.
 */
@Composable
private fun voiceLabelText(label: ProfileVoiceLabel): String = when (label) {
    is ProfileVoiceLabel.Named -> label.name
    ProfileVoiceLabel.System -> stringResource(R.string.profile_voice_system)
    ProfileVoiceLabel.NotSelected -> stringResource(R.string.profile_voice_none)
}

/**
 * Hàng tài khoản đầu màn hình. Khi đang tải trạng thái, giữ nguyên chiều cao nhưng để trống và không bấm được.
 *
 * @param authState Trạng thái đăng nhập.
 * @param onLoginClick Mở màn đăng nhập.
 * @param onAccountClick Mở thông tin tài khoản.
 */
@Composable
private fun ProfileAccountRow(
    authState: AuthState,
    onLoginClick: () -> Unit,
    onAccountClick: () -> Unit
) {
    val user = (authState as? AuthState.Authenticated)?.user
    val isLoading = authState is AuthState.Loading
    val title = when {
        user != null -> user.displayName
        isLoading -> ""
        else -> stringResource(R.string.auth_profile_btn_login)
    }
    val subtitle = when {
        user != null -> user.email
        isLoading -> ""
        else -> stringResource(R.string.auth_profile_guest_subtitle)
    }
    val rowModifier = if (isLoading) {
        Modifier.clearAndSetSemantics { }
    } else {
        Modifier.clickable(role = Role.Button, onClick = if (user != null) onAccountClick else onLoginClick)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(rowModifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            if (user != null) {
                Text(
                    text = user.displayName.firstOrNull()?.uppercaseChar()?.toString() ?: "U",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.clearAndSetSemantics { }
                )
            } else if (!isLoading) {
                Icon(
                    imageVector = Icons.Outlined.Person,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (user != null) 1 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (!isLoading) {
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Xem trước tab Cá nhân khi đã đăng nhập: sáng, tối và chữ phóng to.
 */
@Preview(name = "Sáng 360dp", widthDp = 360, heightDp = 1100)
@Preview(name = "Tối 360dp", widthDp = 360, heightDp = 1100, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, heightDp = 1300, fontScale = 1.3f)
@Composable
fun ProfileContentPreview() {
    ProfilePreviewHost(
        authState = AuthState.Authenticated(
            User(
                id = "preview-user",
                email = "nguyen.tran.hoang.phuong.thao.doc.truyen@example.com",
                displayName = "Nguyễn Trần Hoàng Phương Thảo Yêu Đọc Truyện"
            )
        )
    )
}

/**
 * Xem trước tab Cá nhân khi chưa đăng nhập.
 */
@Preview(name = "Chưa đăng nhập", widthDp = 360, heightDp = 1100)
@Composable
fun ProfileContentGuestPreview() {
    ProfilePreviewHost(authState = AuthState.Unauthenticated)
}

/**
 * Khung dựng dữ liệu mẫu cho các bản xem trước.
 *
 * @param authState Trạng thái đăng nhập mẫu.
 */
@Composable
private fun ProfilePreviewHost(authState: AuthState) {
    EpubProTheme(darkTheme = isSystemInDarkTheme()) {
        Surface {
            ProfileContent(
                state = ProfileContentState(
                    authState = authState,
                    readerSettings = ReaderSettings(),
                    ttsSettings = TtsSettings(isAiVoice = true, voiceId = "ngoc_huyen_new", speed = 1.25f),
                    baseUrl = "https://api.may-chu-doc-truyen.example.com/v1/",
                    versionName = "1.0.0"
                ),
                onLoginClick = {},
                onAccountClick = {},
                onAudioClick = {},
                onReadingDefaultsClick = {},
                onPageTurnClick = {},
                onAutoResumeChange = {},
                onAppearanceClick = {},
                onContentFilterClick = {},
                onConvertDictionariesClick = {},
                onStorageClick = {},
                onServerClick = {},
                onUpdateClick = {},
                onLogoutClick = {},
                appLockSection = {
                    ProfileSection(title = stringResource(SecurityR.string.app_lock_section_title)) {
                        ProfileToggleRow(
                            title = stringResource(SecurityR.string.app_lock_setting_title),
                            subtitle = stringResource(SecurityR.string.app_lock_setting_subtitle),
                            icon = Icons.Outlined.Fingerprint,
                            checked = false,
                            onCheckedChange = {}
                        )
                    }
                },
                librarySyncSection = {},
                libraryBackupSection = {}
            )
        }
    }
}
