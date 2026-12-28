package com.epubpro.feature.library

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.Flow

/**
 * Hiện lần lượt từng [UserMessage] của một màn. Màn không còn hiển thị thì ngừng nhận, thông báo gửi lúc đó đợi trong
 * hàng của ViewModel tới khi màn quay lại. Mỗi thông báo chỉ được nhận một lần: cái đang hiện mà rời màn thì mất luôn.
 *
 * Chỉ gọi một lần cho mỗi [events], vì hai nơi cùng nhận sẽ giành nhau thông báo.
 *
 * @param events Hàng thông báo một lần của ViewModel.
 * @param snackbarHostState Nơi hiện thông báo, cũng dùng được cho Snackbar khác của màn.
 */
@Composable
internal fun UserMessageSnackbarEffect(events: Flow<UserMessage>, snackbarHostState: SnackbarHostState) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val context by rememberUpdatedState(LocalContext.current)
    LaunchedEffect(events, lifecycleOwner, snackbarHostState) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            events.collect { message ->
                snackbarHostState.showSnackbar(
                    context.getString(message.textRes, *message.formatArgs.toTypedArray())
                )
            }
        }
    }
}
