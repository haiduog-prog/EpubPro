package com.epubpro.app

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.DateUtils
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.epubpro.core.designsystem.R
import com.epubpro.core.reader.tts.PlaybackInterruptions
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Kiểm tra một lần khi mở app xem lần nghe trước có bị máy tắt giữa chừng không.
 *
 * @param interruptions Nơi nhận ra và nhớ các lần bị ngắt.
 */
@HiltViewModel
class PlaybackInterruptionViewModel @Inject constructor(
    private val interruptions: PlaybackInterruptions
) : ViewModel() {
    private val _interruptedAt = MutableStateFlow<Long?>(null)

    /** Lúc lần nghe trước bị ngắt (epoch ms), hoặc `null` khi không có gì để báo. */
    val interruptedAt: StateFlow<Long?> = _interruptedAt.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) { _interruptedAt.value = interruptions.findLatest() }
    }

    /** Đóng thông báo và không báo lại lần này nữa. */
    fun dismiss() {
        _interruptedAt.value?.let(interruptions::acknowledge)
        _interruptedAt.value = null
    }
}

/**
 * Báo lần nghe trước bị máy tắt giữa chừng và chỉ chỗ cho app chạy nền. Không vẽ gì nếu không có chuyện đó.
 *
 * @param viewModel Nơi giữ kết quả kiểm tra.
 */
@Composable
fun PlaybackInterruptionDialog(viewModel: PlaybackInterruptionViewModel = hiltViewModel()) {
    val interruptedAt by viewModel.interruptedAt.collectAsState()
    val context = LocalContext.current
    val time = interruptedAt ?: return
    AlertDialog(
        onDismissRequest = viewModel::dismiss,
        title = { Text(text = stringResource(R.string.playback_interrupted_title)) },
        text = {
            Text(
                text = stringResource(
                    R.string.playback_interrupted_message,
                    DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE)
                )
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    viewModel.dismiss()
                    context.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null)
                        )
                    )
                }
            ) { Text(text = stringResource(R.string.playback_interrupted_open_settings)) }
        },
        dismissButton = {
            TextButton(onClick = viewModel::dismiss) { Text(text = stringResource(R.string.action_close)) }
        }
    )
}
