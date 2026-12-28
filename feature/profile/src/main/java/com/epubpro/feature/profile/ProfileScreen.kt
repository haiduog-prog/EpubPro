package com.epubpro.feature.profile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.theme.EpubProAccentPalette
import com.epubpro.core.designsystem.theme.accentHueChroma
import com.epubpro.core.designsystem.theme.resolveAccentColors
import com.epubpro.domain.model.AppAccentTheme
import com.epubpro.domain.model.AppThemeMode
import com.epubpro.domain.model.AuthState
import com.epubpro.domain.model.User
import kotlinx.coroutines.launch

/**
 * Màn hình Cá nhân: hàng tài khoản và các nhóm cài đặt dạng danh sách phẳng, mỗi hàng hiện giá trị đang dùng.
 *
 * @param onNavigateToLogin Callback mở màn hình Đăng nhập / Đăng ký.
 * @param onNavigateToAudioSettings Callback mở cài đặt âm thanh TTS.
 * @param onNavigateToReadingDefaults Callback mở cài đặt mặc định đọc.
 * @param onNavigateToPageTurnControl Callback mở thẳng màn Điều khiển chuyển trang (cử chỉ vuốt, vùng chạm, nút âm lượng).
 * @param onNavigateToContentFilter Callback mở màn hình lọc nội dung.
 * @param onNavigateToConvertDictionaries Callback mở màn hình từ điển Convert.
 * @param onNavigateToStorage Callback mở màn dung lượng.
 * @param onOpenOnlineNovel Callback mở trang truyện trên máy chủ theo mã truyện.
 * @param onOpenWebPage Callback mở một trang web trong trình duyệt của app.
 * @param viewModel ViewModel quản lý dữ liệu cấu hình và trạng thái tài khoản.
 */
@Composable
fun ProfileScreen(
    onNavigateToLogin: () -> Unit = {},
    onNavigateToAudioSettings: () -> Unit = {},
    onNavigateToReadingDefaults: () -> Unit = {},
    onNavigateToPageTurnControl: () -> Unit = {},
    onNavigateToContentFilter: () -> Unit = {},
    onNavigateToConvertDictionaries: () -> Unit = {},
    onNavigateToStorage: () -> Unit = {},
    onOpenOnlineNovel: (String) -> Unit = {},
    onOpenWebPage: (String) -> Unit = {},
    viewModel: ProfileViewModel = hiltViewModel()
) {
    var showServerSettingsDialog by rememberSaveable { mutableStateOf(false) }
    var showLogoutConfirmDialog by rememberSaveable { mutableStateOf(false) }
    var showAccountDetailDialog by rememberSaveable { mutableStateOf(false) }
    var showAppearanceSheet by rememberSaveable { mutableStateOf(false) }

    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val readerSettings by viewModel.readerSettings.collectAsStateWithLifecycle()
    val ttsSettings by viewModel.ttsSettings.collectAsStateWithLifecycle()
    val baseUrl by viewModel.baseUrl.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val versionName = remember(context) {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
    }

    ProfileContent(
        state = ProfileContentState(
            authState = authState,
            readerSettings = readerSettings,
            ttsSettings = ttsSettings,
            baseUrl = baseUrl,
            versionName = versionName,
            updateState = updateState
        ),
        onLoginClick = onNavigateToLogin,
        onAccountClick = { showAccountDetailDialog = true },
        onAudioClick = onNavigateToAudioSettings,
        onReadingDefaultsClick = onNavigateToReadingDefaults,
        onPageTurnClick = onNavigateToPageTurnControl,
        onAutoResumeChange = viewModel::setAutoResumeLastBook,
        onAppearanceClick = { showAppearanceSheet = true },
        onContentFilterClick = onNavigateToContentFilter,
        onConvertDictionariesClick = onNavigateToConvertDictionaries,
        onStorageClick = onNavigateToStorage,
        onServerClick = { showServerSettingsDialog = true },
        onUpdateClick = viewModel::onUpdateRowClick,
        onLogoutClick = { showLogoutConfirmDialog = true },
        appLockSection = { AppLockSettingsSection(manager = viewModel.appLockManager) },
        librarySyncSection = {
            val syncStatus by viewModel.librarySync.status.collectAsStateWithLifecycle()
            val syncReport by viewModel.librarySync.report.collectAsStateWithLifecycle()
            val otherBooks by viewModel.librarySync.otherDeviceBooks.collectAsStateWithLifecycle(emptyList())
            var isOtherBooksOpen by rememberSaveable { mutableStateOf(false) }
            LibrarySyncSection(
                status = syncStatus,
                report = syncReport,
                onEnabledChange = viewModel.librarySync::setEnabled,
                onSyncNow = { viewModel.librarySync.requestSync(isUserRequest = true) },
                onLogin = onNavigateToLogin,
                onUseCurrentAccount = viewModel.librarySync::useDataForCurrentAccount,
                otherDeviceBookCount = otherBooks.size,
                onShowOtherDeviceBooks = { isOtherBooksOpen = true }
            )
            if (isOtherBooksOpen && otherBooks.isNotEmpty()) {
                OtherDeviceBooksSheet(
                    books = otherBooks,
                    onOpenNovel = { novelId ->
                        isOtherBooksOpen = false
                        onOpenOnlineNovel(novelId)
                    },
                    onOpenWeb = { url ->
                        isOtherBooksOpen = false
                        onOpenWebPage(url)
                    },
                    onDismiss = { isOtherBooksOpen = false }
                )
            }
        },
        libraryBackupSection = { LibraryBackupSection(viewModel.libraryBackupManager, viewModel.libraryAutoBackup) }
    )

    if (showServerSettingsDialog) {
        ServerSettingsDialog(
            onDismissRequest = { showServerSettingsDialog = false },
            serverPreferencesManager = viewModel.serverPreferencesManager,
            onlineNovelRepository = viewModel.onlineNovelRepository
        )
    }

    if (showAccountDetailDialog) {
        val currentUser = (authState as? AuthState.Authenticated)?.user
        if (currentUser != null) {
            AccountDetailDialog(
                user = currentUser,
                onDismiss = { showAccountDetailDialog = false }
            )
        }
    }

    if (showAppearanceSheet) {
        AppearancePickerBottomSheet(
            selectedAccent = readerSettings.appAccentTheme,
            selectedMode = readerSettings.appThemeMode,
            customAccentArgb = readerSettings.appCustomAccentArgb,
            onSelectAccent = viewModel::setAppAccentTheme,
            onApplyCustomAccent = viewModel::setAppCustomAccent,
            onSelectMode = viewModel::setAppThemeMode,
            onDismiss = { showAppearanceSheet = false }
        )
    }

    if (showLogoutConfirmDialog) {
        val currentUser = (authState as? AuthState.Authenticated)?.user
        LogoutConfirmDialog(
            userName = currentUser?.displayName ?: "",
            onDismiss = { showLogoutConfirmDialog = false },
            onConfirm = {
                showLogoutConfirmDialog = false
                viewModel.logout()
            }
        )
    }
}

/**
 * Hộp thoại xác nhận đăng xuất khỏi tài khoản.
 *
 * @param userName Tên người dùng đang đăng nhập.
 * @param onDismiss Callback khi người dùng hủy.
 * @param onConfirm Callback khi người dùng xác nhận đăng xuất.
 */
@Composable
private fun LogoutConfirmDialog(
    userName: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.auth_logout_title),
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Serif
            )
        },
        text = {
            Text(
                text = stringResource(R.string.auth_logout_confirm_msg, userName),
                fontSize = 14.sp,
                lineHeight = 20.sp
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            ) {
                Text(
                    text = stringResource(R.string.auth_btn_logout),
                    color = MaterialTheme.colorScheme.onError
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.action_cancel))
            }
        }
    )
}

/**
 * Hộp thoại hiển thị chi tiết hồ sơ tài khoản người dùng và trạng thái phiên đăng nhập.
 *
 * @param user Thông tin người dùng hiện tại.
 * @param onDismiss Callback đóng hộp thoại.
 */
@Composable
private fun AccountDetailDialog(
    user: User,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.auth_profile_edit_account_title),
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Serif,
                fontSize = 18.sp
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                AccountInfoRow(
                    label = stringResource(R.string.auth_account_detail_name),
                    value = user.displayName
                )
                Spacer(modifier = Modifier.height(10.dp))
                AccountInfoRow(
                    label = stringResource(R.string.auth_account_detail_email),
                    value = user.email
                )
                Spacer(modifier = Modifier.height(10.dp))
                AccountInfoRow(
                    label = stringResource(R.string.auth_account_detail_id),
                    value = user.id.take(16) + "..."
                )
                Spacer(modifier = Modifier.height(10.dp))
                AccountInfoRow(
                    label = stringResource(R.string.auth_account_detail_provider),
                    value = user.provider.name
                )
                if (user.membershipTier.isNotBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    AccountInfoRow(
                        label = stringResource(R.string.auth_account_detail_tier),
                        value = user.membershipTier
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                AccountInfoRow(
                    label = stringResource(R.string.auth_account_detail_token_status),
                    value = stringResource(R.string.auth_account_detail_token_valid)
                )
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}

/**
 * Một hàng hiển thị nhãn và giá trị thông tin trong hộp thoại tài khoản.
 *
 * @param label Tên trường thông tin.
 * @param value Giá trị hiển thị.
 */
@Composable
private fun AccountInfoRow(
    label: String,
    value: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

/**
 * Lấy tên hiển thị tiếng Việt cho một [AppAccentTheme].
 *
 * @param accent Bộ màu chủ đạo.
 * @return Chuỗi tên hiển thị từ `strings.xml`.
 */
@Composable
internal fun accentDisplayName(accent: AppAccentTheme): String = stringResource(
    when (accent) {
        AppAccentTheme.WARM_PAPER -> R.string.accent_warm_paper_name
        AppAccentTheme.PURE_INK -> R.string.accent_pure_ink_name
        AppAccentTheme.CRISP_GRAPHITE -> R.string.accent_crisp_graphite_name
        AppAccentTheme.TERRACOTTA -> R.string.accent_terracotta_name
        AppAccentTheme.CUSTOM -> R.string.accent_custom_name
    }
)

/**
 * Lấy nhãn mô tả ngắn cho một [AppAccentTheme] hiển thị trong thẻ chọn màu.
 *
 * @param accent Bộ màu chủ đạo.
 * @return Chuỗi nhãn mô tả từ `strings.xml`.
 */
@Composable
private fun accentTagLabel(accent: AppAccentTheme): String = stringResource(
    when (accent) {
        AppAccentTheme.WARM_PAPER -> R.string.accent_warm_paper_tag
        AppAccentTheme.PURE_INK -> R.string.accent_pure_ink_tag
        AppAccentTheme.CRISP_GRAPHITE -> R.string.accent_crisp_graphite_tag
        AppAccentTheme.TERRACOTTA -> R.string.accent_terracotta_tag
        AppAccentTheme.CUSTOM -> R.string.accent_custom_tag
    }
)

/**
 * Lấy tên hiển thị tiếng Việt cho chế độ sáng/tối [AppThemeMode].
 *
 * @param mode Chế độ hiển thị.
 * @return Chuỗi tên hiển thị từ `strings.xml`.
 */
@Composable
internal fun themeModeDisplayName(mode: AppThemeMode): String = stringResource(
    when (mode) {
        AppThemeMode.LIGHT -> R.string.appearance_mode_light
        AppThemeMode.DARK -> R.string.appearance_mode_dark
        AppThemeMode.SYSTEM -> R.string.appearance_mode_system
    }
)

/**
 * Bottom sheet chọn chế độ sáng/tối và màu chủ đạo kiểu Telegram / Pocket Casts.
 * Chế độ và các bộ màu dựng sẵn áp dụng ngay khi chạm; thẻ "Tự chọn" mở bảng chọn màu phủ lên bảng này
 * và chỉ lưu khi người dùng bấm Áp dụng. Back, vuốt xuống hay chạm ra ngoài ở bảng chọn màu quay về bảng này.
 *
 * @param selectedAccent Chủ đề màu nhấn đang hoạt động.
 * @param selectedMode Chế độ sáng/tối đang hoạt động.
 * @param customAccentArgb Màu tự chọn đang lưu.
 * @param onSelectAccent Callback khi người dùng chọn màu chủ đạo mới.
 * @param onApplyCustomAccent Callback khi người dùng áp dụng màu tự chọn.
 * @param onSelectMode Callback khi người dùng đổi chế độ sáng/tối.
 * @param onDismiss Callback đóng bottom sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppearancePickerBottomSheet(
    selectedAccent: AppAccentTheme,
    selectedMode: AppThemeMode,
    customAccentArgb: Int,
    onSelectAccent: (AppAccentTheme) -> Unit,
    onApplyCustomAccent: (Int) -> Unit,
    onSelectMode: (AppThemeMode) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // Màu nháp của bảng tự chọn; chỉ ghi vào cài đặt khi bấm Áp dụng.
    var showColorPicker by rememberSaveable { mutableStateOf(false) }
    var draftHue by rememberSaveable { mutableStateOf(0f) }
    var draftChroma by rememberSaveable { mutableStateOf(0f) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.appearance_sheet_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.appearance_sheet_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Chế độ hiển thị: Sáng / Tối / Hệ thống (thanh segmented tránh cắt chữ trên màn hẹp)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.appearance_mode_label),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(4.dp)
                            .selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        AppThemeMode.entries.forEach { mode ->
                            val isSelected = mode == selectedMode
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .selectable(
                                        selected = isSelected,
                                        role = Role.RadioButton,
                                        onClick = { onSelectMode(mode) }
                                    ),
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    Color.Transparent
                                }
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = themeModeDisplayName(mode),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Lưới 2x2 chọn màu chủ đạo theo đúng form mẫu xem trước
            Column(
                modifier = Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.appearance_accent_label),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val rows = remember { AppAccentTheme.entries.filter { it != AppAccentTheme.CUSTOM }.chunked(2) }
                rows.forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowItems.forEach { accent ->
                            AccentPresetCard(
                                accent = accent,
                                swatches = EpubProAccentPalette.fromName(accent.name).previewSwatches,
                                isSelected = accent == selectedAccent,
                                onClick = { onSelectAccent(accent) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (rowItems.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
                val customSwatches = remember(customAccentArgb) { customAccentSwatches(customAccentArgb) }
                AccentPresetCard(
                    accent = AppAccentTheme.CUSTOM,
                    swatches = customSwatches,
                    isSelected = selectedAccent == AppAccentTheme.CUSTOM,
                    onClick = {
                        val (hue, chroma) = accentHueChroma(customAccentArgb)
                        draftHue = hue
                        draftChroma = chroma
                        showColorPicker = true
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    // M3 1.2.1 không cho chặn Back trong bottom sheet nên phần chọn màu là một bảng riêng phủ lên trên.
    if (showColorPicker) {
        val pickerSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val scope = rememberCoroutineScope()
        val closePicker: () -> Unit = {
            scope.launch { pickerSheetState.hide() }.invokeOnCompletion { showColorPicker = false }
        }
        ModalBottomSheet(
            onDismissRequest = { showColorPicker = false },
            sheetState = pickerSheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            // Bảng dưới đã có lớp làm tối.
            scrimColor = Color.Transparent
        ) {
            AccentColorPicker(
                hue = draftHue,
                chroma = draftChroma,
                onDraftChange = { hue, chroma ->
                    draftHue = hue
                    draftChroma = chroma
                },
                onCancel = closePicker,
                onApply = { argb ->
                    onApplyCustomAccent(argb)
                    closePicker()
                }
            )
        }
    }
}

/**
 * Lấy 5 màu xem trước cho thẻ "Tự chọn" từ bảng màu sinh bởi màu đang lưu.
 *
 * @param argb Màu gốc tự chọn.
 * @return Màu chính, phụ, nền nhấn, nền sáng và nền tối.
 */
private fun customAccentSwatches(argb: Int): List<Color> {
    val colors = resolveAccentColors(AppAccentTheme.CUSTOM.name, argb)
    val light = colors.lightColorScheme
    return listOf(
        light.primary,
        light.secondary,
        light.primaryContainer,
        light.background,
        colors.darkColorScheme.background
    )
}

/**
 * Thẻ chọn một bộ màu chủ đạo hiển thị tên, nhãn tham chiếu và 5 chấm màu xem trước.
 *
 * @param accent Bộ màu đại diện.
 * @param swatches Các màu của hàng chấm xem trước.
 * @param isSelected `true` nếu đây là màu đang được chọn.
 * @param onClick Callback khi người dùng chạm chọn bộ màu.
 * @param modifier Modifier tùy biến bố cục.
 */
@Composable
private fun AccentPresetCard(
    accent: AppAccentTheme,
    swatches: List<Color>,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val name = accentDisplayName(accent)
    val tag = accentTagLabel(accent)
    val borderColor = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .selectable(
                selected = isSelected,
                // Thẻ tự chọn mở phần chọn màu chứ không áp dụng ngay.
                role = if (accent == AppAccentTheme.CUSTOM) Role.Button else Role.RadioButton,
                onClick = onClick
            ),
        shape = RoundedCornerShape(16.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = BorderStroke(
            width = if (isSelected) 2.dp else 1.dp,
            color = borderColor
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (isSelected) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Text(
                    text = tag,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                swatches.forEach { swatch ->
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(swatch)
                            .border(
                                width = 0.5.dp,
                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                                shape = CircleShape
                            )
                    )
                }
            }
        }
    }
}
