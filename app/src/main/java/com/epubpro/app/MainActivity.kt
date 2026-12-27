package com.epubpro.app

import android.app.UiModeManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.compose.rememberNavController
import com.epubpro.app.intent.ExternalBookImportHandler
import com.epubpro.app.intent.SharedLinkParser
import com.epubpro.app.navigation.AppNavHost
import com.epubpro.app.shortcut.BookEntryContract
import com.epubpro.core.designsystem.theme.EpubProAccentColors
import com.epubpro.core.designsystem.theme.EpubProTheme
import com.epubpro.core.designsystem.theme.resolveAccentColors
import com.epubpro.core.security.AppLockGate
import com.epubpro.core.security.AppLockManager
import com.epubpro.core.reader.tts.TtsOpenBookContract
import com.epubpro.core.reader.tts.TtsOpenBookRequest
import com.epubpro.core.reader.tts.TtsService
import com.epubpro.core.reader.tts.TtsWidgetContract
import com.epubpro.core.storage.ReaderPreferencesManager
import com.epubpro.core.storage.TtsBubblePreferencesManager
import com.epubpro.core.storage.update.AppUpdateManager
import com.epubpro.domain.model.AppThemeMode
import com.epubpro.domain.model.BookSourceFormat
import com.epubpro.domain.repository.AuthRepository
import com.epubpro.domain.repository.BookRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Activity duy nhất của app. Kế thừa [FragmentActivity] vì hộp thoại xác thực khoá app (BiometricPrompt) cần nó.
 */
@AndroidEntryPoint
class MainActivity : FragmentActivity() {
    @Inject
    lateinit var bubblePreferencesManager: TtsBubblePreferencesManager

    @Inject
    lateinit var readerPreferencesManager: ReaderPreferencesManager

    @Inject
    lateinit var bookRepository: BookRepository

    @Inject
    lateinit var appLockManager: AppLockManager

    @Inject
    lateinit var authRepository: AuthRepository

    @Inject
    lateinit var appUpdateManager: AppUpdateManager

    private val intentViewModel: MainIntentViewModel by viewModels()
    private var bubbleStartupRestored = false
    private var hasDispatchedStartupBook = false
    private var autoResumeJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val isFromHistory = (intent?.flags ?: 0) and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        val shouldProcessIntent = savedInstanceState == null && !isFromHistory
        val hasExplicitOpenBook = shouldProcessIntent &&
            (dispatchOpenBookRequest(intent) || dispatchBookEntryRequest(intent))
        val hasExplicitOpenLibrary = shouldProcessIntent && dispatchOpenLibraryRequest(intent)
        val hasExplicitImportBook = shouldProcessIntent && dispatchImportBookRequest(intent)
        val hasExplicitSharedLink = shouldProcessIntent && dispatchSharedLinkRequest(intent)

        if (savedInstanceState == null && !hasExplicitSharedLink && !hasExplicitOpenBook && !hasExplicitOpenLibrary && !hasExplicitImportBook) {
            checkAndAutoResumeLastBook()
        }
        collectNotices()

        // Đặt thanh hệ thống và nền cửa sổ trước khung hình Compose đầu tiên để không chớp sai màu.
        applyStartupWindowTheme()
        setContent {
            // Chỉ theo dõi các trường giao diện để đổi cài đặt đọc không recompose gốc app.
            val settingsState = readerPreferencesManager.settings.collectAsState()
            val appThemeMode by remember { derivedStateOf { settingsState.value.appThemeMode } }
            val appAccentTheme by remember { derivedStateOf { settingsState.value.appAccentTheme } }
            val appCustomAccentArgb by remember { derivedStateOf { settingsState.value.appCustomAccentArgb } }
            val systemDark = isSystemInDarkTheme()
            val useDarkTheme = when (appThemeMode) {
                AppThemeMode.LIGHT -> false
                AppThemeMode.DARK -> true
                AppThemeMode.SYSTEM -> systemDark
            }
            val accentColors = remember(appAccentTheme, appCustomAccentArgb) {
                resolveAccentColors(appAccentTheme.name, appCustomAccentArgb)
            }
            val windowBackgroundArgb = backgroundArgb(accentColors, useDarkTheme)
            // Khai báo trước EpubProTheme để chạy trước effect của Reader, Reader ghi đè sau cùng.
            DisposableEffect(useDarkTheme, windowBackgroundArgb) {
                applyWindowTheme(useDarkTheme, windowBackgroundArgb)
                onDispose { }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                LaunchedEffect(appThemeMode) {
                    // Để cửa sổ khởi động của hệ thống đúng màu. AUTO ở cấp ứng dụng nghĩa là theo hệ thống.
                    getSystemService(UiModeManager::class.java)?.setApplicationNightMode(
                        when (appThemeMode) {
                            AppThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
                            AppThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
                            AppThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
                        }
                    )
                }
            }

            EpubProTheme(
                darkTheme = useDarkTheme,
                accentColors = accentColors
            ) {
                val navController = rememberNavController()
                // Khoá app phủ lên trên điều hướng; khi khoá tắt chỉ vẽ AppNavHost như trước.
                AppLockGate(manager = appLockManager) {
                    AppNavHost(
                        navController = navController,
                        openBookRequests = intentViewModel.openBookRequests,
                        openLibraryRequests = intentViewModel.openLibraryRequests,
                        openComicRequests = intentViewModel.openComicRequests,
                        openBrowserRequests = intentViewModel.openBrowserRequests,
                        sessionExpiredEvents = authRepository.sessionExpiredEvents
                    )
                    PlaybackInterruptionDialog()
                    AppUpdatePrompt(manager = appUpdateManager, navController = navController)
                }
            }
        }
    }

    /**
     * Áp giao diện cửa sổ theo cài đặt đã lưu và chế độ hệ thống, dùng trước khi dựng Compose.
     */
    private fun applyStartupWindowTheme() {
        val settings = readerPreferencesManager.getSettings()
        val useDarkTheme = when (settings.appThemeMode) {
            AppThemeMode.LIGHT -> false
            AppThemeMode.DARK -> true
            AppThemeMode.SYSTEM -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        }
        val accentColors = resolveAccentColors(settings.appAccentTheme.name, settings.appCustomAccentArgb)
        applyWindowTheme(useDarkTheme, backgroundArgb(accentColors, useDarkTheme))
    }

    /**
     * Lấy màu nền của bộ màu nhận diện theo chế độ sáng/tối.
     *
     * @param accentColors Cặp bảng màu đang chọn.
     * @param useDarkTheme `true` nếu đang dùng nền tối.
     * @return Màu nền dạng ARGB.
     */
    private fun backgroundArgb(accentColors: EpubProAccentColors, useDarkTheme: Boolean): Int {
        val colorScheme = if (useDarkTheme) accentColors.darkColorScheme else accentColors.lightColorScheme
        return colorScheme.background.toArgb()
    }

    /**
     * Đồng bộ thanh hệ thống edge-to-edge và nền cửa sổ với theme của app (có thể khác theme hệ thống).
     *
     * @param useDarkTheme `true` nếu app đang dùng nền tối.
     * @param backgroundArgb Màu nền cửa sổ dạng ARGB.
     */
    private fun applyWindowTheme(useDarkTheme: Boolean, backgroundArgb: Int) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { useDarkTheme },
            // Hai lớp phủ trùng mặc định của enableEdgeToEdge().
            navigationBarStyle = SystemBarStyle.auto(
                Color.argb(0xe6, 0xff, 0xff, 0xff),
                Color.argb(0x80, 0x1b, 0x1b, 0x1b)
            ) { useDarkTheme }
        )
        window.setBackgroundDrawable(ColorDrawable(backgroundArgb))
    }

    /**
     * Khi app đang khoá, không cho phím đi vào cây View (WebView của Reader giữ focus sẽ lật trang bằng phím âm
     * lượng hay bàn phím ngay dưới màn khoá). Phím vẫn tới callback của Activity, nên Back vẫn tới màn khoá và
     * phím âm lượng vẫn chỉnh âm lượng của hệ thống.
     *
     * @param event Sự kiện phím.
     * @return `true` nếu sự kiện đã được xử lý.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (appLockManager.locked.value) {
            return event.dispatch(this, window.decorView.keyDispatcherState, this)
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onStart() {
        super.onStart()
        appUpdateManager.checkIfDue()
    }

    override fun onPostResume() {
        super.onPostResume()
        if (!bubbleStartupRestored) {
            bubbleStartupRestored = true
            restoreEnabledAudioBubble()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val hasExplicitOpenBook = dispatchOpenBookRequest(intent) || dispatchBookEntryRequest(intent)
        val hasExplicitOpenLibrary = dispatchOpenLibraryRequest(intent)
        val hasExplicitImportBook = dispatchImportBookRequest(intent)
        val hasExplicitSharedLink = dispatchSharedLinkRequest(intent)
        if (hasExplicitOpenBook || hasExplicitOpenLibrary || hasExplicitImportBook || hasExplicitSharedLink) {
            autoResumeJob?.cancel()
        }
    }

    /**
     * Thu thông báo một lần từ [MainIntentViewModel] (kết quả nạp sách) và hiển thị Toast khi Activity
     * đang ở trạng thái STARTED; thông báo phát lúc app ở nền được giữ lại tới khi quay lại.
     */
    private fun collectNotices() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                intentViewModel.notices.collect(::showNotice)
            }
        }
    }

    /**
     * Hiển thị một thông báo từ ViewModel dưới dạng Toast.
     *
     * @param notice Thông báo cần hiển thị.
     */
    private fun showNotice(notice: MainIntentNotice) {
        val message = getString(notice.resId, *notice.args.toTypedArray())
        Toast.makeText(this, message, if (notice.isLong) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    /**
     * Kiểm tra cấu hình và tự động mở cuốn sách vừa đọc gần nhất khi khởi động ứng dụng mới.
     */
    private fun checkAndAutoResumeLastBook() {
        if (hasDispatchedStartupBook) return
        val settings = readerPreferencesManager.getSettings()
        if (!settings.autoResumeLastBookOnStartup) return

        autoResumeJob = lifecycleScope.launch {
            val latestBook = bookRepository.getLatestReadBook() ?: return@launch
            if (!isActive) return@launch
            hasDispatchedStartupBook = true
            if (latestBook.sourceFormat == BookSourceFormat.CBZ) {
                intentViewModel.dispatchOpenComic(latestBook.id)
                return@launch
            }
            intentViewModel.dispatch(
                TtsOpenBookRequest(
                    bookId = latestBook.id,
                    // Không truyền chương: Reader tự khôi phục chương/trang đã lưu và vẫn kiểm tra
                    // tiến độ mới hơn trên server (truyền chương sẽ bị coi là người dùng chọn chương).
                    chapterIndex = TtsOpenBookContract.NO_CHAPTER_OVERRIDE,
                    openTtsPlayer = false
                )
            )
        }
    }

    /**
     * Phân tích và chuyển tiếp yêu cầu mở sách từ Intent.
     *
     * @param intent Intent nhận được từ hệ thống hoặc widget/notification.
     * @return true nếu intent chứa yêu cầu mở sách hợp lệ, ngược lại false.
     */
    private fun dispatchOpenBookRequest(intent: Intent?): Boolean {
        // Action nội bộ chỉ được tin khi đi qua alias không export; app khác gọi thẳng MainActivity bị bỏ qua.
        if (!TtsOpenBookContract.isInternalEntry(intent)) return false
        val request = TtsOpenBookContract.parse(intent) ?: return false
        intentViewModel.dispatch(request)
        intent?.apply {
            action = null
            removeExtra(TtsOpenBookContract.EXTRA_BOOK_ID)
            removeExtra(TtsOpenBookContract.EXTRA_CHAPTER_INDEX)
            removeExtra(TtsOpenBookContract.EXTRA_OPEN_TTS_PLAYER)
        }
        return true
    }

    /**
     * Mở sách từ lối tắt màn hình chính; Reader tự tiếp tục từ tiến độ đã lưu.
     *
     * @param intent Intent nhận được từ launcher.
     * @return true nếu intent là yêu cầu mở sách theo lối tắt hợp lệ đi qua alias nội bộ, ngược lại false.
     */
    private fun dispatchBookEntryRequest(intent: Intent?): Boolean {
        if (!TtsOpenBookContract.isInternalEntry(intent)) return false
        val bookId = BookEntryContract.parseBookId(intent) ?: return false
        intentViewModel.openBookEntry(bookId)
        intent?.apply {
            action = null
            removeExtra(BookEntryContract.EXTRA_BOOK_ID)
        }
        return true
    }

    /**
     * Phân tích và chuyển tiếp yêu cầu mở màn hình kệ sách từ Intent.
     *
     * @param intent Intent nhận được từ hệ thống.
     * @return true nếu intent chứa action mở kệ sách, ngược lại false.
     */
    private fun dispatchOpenLibraryRequest(intent: Intent?): Boolean {
        if (intent?.action != TtsWidgetContract.ACTION_OPEN_LIBRARY) return false
        if (!TtsOpenBookContract.isInternalEntry(intent)) return false
        intentViewModel.dispatchOpenLibrary()
        intent.action = null
        return true
    }

    /**
     * Mở trình duyệt tích hợp khi ứng dụng khác chia sẻ một liên kết http(s) dạng văn bản.
     *
     * @param intent Intent nhận được từ hệ thống.
     * @return true nếu intent chứa liên kết hợp lệ và đã được chuyển tới trình duyệt.
     */
    private fun dispatchSharedLinkRequest(intent: Intent?): Boolean {
        val baseMime = intent?.type?.substringBefore(';')?.trim()
        if (intent?.action != Intent.ACTION_SEND || !baseMime.equals("text/plain", ignoreCase = true)) return false
        // Extra từ app khác có thể hỏng; lỗi unparcel không được làm crash Activity.
        val sharedText = runCatching { intent.getStringExtra(Intent.EXTRA_TEXT) }.getOrNull()
        val url = SharedLinkParser.extractUrl(sharedText) ?: return false
        intentViewModel.dispatchOpenBrowser(url)
        intent.action = null
        intent.removeExtra(Intent.EXTRA_TEXT)
        return true
    }

    /**
     * Phân tích và xử lý yêu cầu nạp sách từ ứng dụng bên ngoài qua Intent.
     *
     * @param intent Intent nhận được từ hệ thống hoặc ứng dụng chia sẻ/mở file.
     * @return true nếu intent chứa yêu cầu nạp sách hợp lệ và đã được tiếp nhận, ngược lại false.
     */
    private fun dispatchImportBookRequest(intent: Intent?): Boolean {
        val request = runCatching {
            ExternalBookImportHandler.parse(intent, contentResolver, privateStorageDirs())
        }.getOrNull() ?: return false
        intentViewModel.importExternalBook(request.uri, request.displayName)
        intent?.apply {
            action = null
            data = null
            removeExtra(Intent.EXTRA_STREAM)
        }
        return true
    }

    /**
     * Liệt kê các thư mục dữ liệu riêng của app không được phép nạp qua `file://`.
     *
     * @return Thư mục dữ liệu credential-encrypted và device-protected của ứng dụng.
     */
    private fun privateStorageDirs(): List<java.io.File> = listOfNotNull(
        java.io.File(applicationInfo.dataDir),
        runCatching { createDeviceProtectedStorageContext().dataDir }.getOrNull()
    )

    private fun restoreEnabledAudioBubble() {
        if (
            bubblePreferencesManager.getPreferences().enabled &&
            Settings.canDrawOverlays(this)
        ) {
            TtsService.syncBubbleState(this, enabled = true)
        }
    }

}
