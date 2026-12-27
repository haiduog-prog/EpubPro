package com.epubpro.feature.reader.tts

import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

/**
 * Cửa sổ chứa màn nghe toàn màn hình, dùng chung cho sách trong máy và truyện online.
 *
 * `Dialog` mặc định nằm lọt giữa thanh trạng thái và thanh điều hướng; ở đây cửa sổ phủ hết màn, nên [content] phải
 * tự chừa chỗ cho hai thanh đó.
 *
 * @param onDismissRequest Gọi khi người dùng bấm Quay lại.
 * @param content Nội dung màn nghe.
 */
@Composable
internal fun ListeningPlayerDialog(onDismissRequest: () -> Unit, content: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = onDismissRequest,
        // Để `usePlatformDefaultWidth = false` thì Compose đặt cửa sổ theo cỡ nội dung, đè lên MATCH_PARENT bên dưới.
        properties = DialogProperties(usePlatformDefaultWidth = true, decorFitsSystemWindows = false)
    ) {
        val view = LocalView.current
        val background = MaterialTheme.colorScheme.background
        SideEffect {
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
            val backgroundArgb = background.toArgb()
            val usesDarkIcons = background.luminance() > 0.5f
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            window.setBackgroundDrawable(ColorDrawable(backgroundArgb))
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.addFlags(
                WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // Mặc định cửa sổ của Dialog bị đặt lọt giữa hai thanh hệ thống, để lộ màn phía sau ở hai mép.
                window.attributes = window.attributes.apply { fitInsetsTypes = 0 }
            }
            window.statusBarColor = backgroundArgb
            window.navigationBarColor = backgroundArgb
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = usesDarkIcons
                isAppearanceLightNavigationBars = usesDarkIcons
            }
        }
        content()
    }
}
