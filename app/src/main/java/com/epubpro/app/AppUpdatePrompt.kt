package com.epubpro.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.withResumed
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import com.epubpro.app.navigation.isTopLevelRoute
import com.epubpro.core.designsystem.R
import com.epubpro.core.storage.update.AppUpdateManager
import com.epubpro.core.storage.update.AppUpdateState
import com.epubpro.feature.profile.AppUpdateDialog
import java.io.File

/**
 * Hộp thoại báo bản mới, tải và mở trình cài đặt. Chỉ hiện ở các tab chính; đang đọc thì đợi tới khi thoát ra.
 *
 * @param manager Nơi giữ trạng thái cập nhật.
 * @param navController Điều hướng của app, để biết đang ở màn nào.
 */
@Composable
fun AppUpdatePrompt(manager: AppUpdateManager, navController: NavHostController) {
    val isVisible by manager.promptVisible.collectAsState()
    val entry by navController.currentBackStackEntryAsState()
    if (!isVisible || !isTopLevelRoute(entry?.destination?.route)) return

    val state by manager.state.collectAsState()
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var canInstall by remember { mutableStateOf(context.packageManager.canRequestPackageInstalls()) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                canInstall = context.packageManager.canRequestPackageInstalls()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val install = { manager.fileToInstall()?.let { openInstaller(context, it) } }
    val isReady = state is AppUpdateState.Ready
    LaunchedEffect(isReady) {
        // Tải xong khi hộp thoại còn mở thì mở luôn trình cài đặt; app đang ở nền thì đợi quay lại.
        if (isReady && canInstall) lifecycle.withResumed { install() }
    }

    AppUpdateDialog(
        state = state,
        canInstall = canInstall,
        onOpenSettings = { openInstallPermission(context) },
        onDownload = manager::download,
        onInstall = { install() },
        onCancel = manager::cancelDownload,
        onLater = manager::remindLater,
        onSkip = manager::skipThisVersion
    )
}

/**
 * Mở trình cài đặt của Android với file đã tải; người dùng xác nhận ở đó.
 *
 * @param context Context của Activity.
 * @param apk File APK đã kiểm tra.
 */
private fun openInstaller(context: Context, apk: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
    // ACTION_VIEW cũng khớp các app nhận mọi loại file (như Termux) nên Android sẽ hỏi "Mở bằng"; action này thì không.
    @Suppress("DEPRECATION")
    val intent = Intent(Intent.ACTION_INSTALL_PACKAGE)
        .setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    startOrToast(context, intent)
}

/**
 * Mở trang cho phép EpubPro cài ứng dụng.
 *
 * @param context Context của Activity.
 */
private fun openInstallPermission(context: Context) = startOrToast(
    context,
    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", context.packageName, null))
)

/**
 * Mở một màn hình của hệ thống, báo Toast nếu máy không có.
 *
 * @param context Context của Activity.
 * @param intent Màn hình cần mở.
 */
private fun startOrToast(context: Context, intent: Intent) {
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.app_update_installer_missing, Toast.LENGTH_LONG).show()
    }
}
