package com.epubpro.feature.library.online

import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.text.AnnotatedString
import com.epubpro.core.designsystem.R

/**
 * Cho nhấn giữ để chọn chữ trong chương online, với hai nút Sao chép và Sửa cách đọc.
 *
 * @param isEnabled `false` thì chữ không chọn được, dùng cho bản gốc vì giọng đọc chỉ đọc bản dịch.
 * @param onEditReading Nhận chữ đang chọn khi người dùng bấm Sửa cách đọc.
 * @param content Nội dung chương.
 */
@Composable
internal fun ReadingSelection(isEnabled: Boolean, onEditReading: (String) -> Unit, content: @Composable () -> Unit) {
    if (!isEnabled) {
        content()
        return
    }
    val view = LocalView.current
    val systemClipboard = LocalClipboardManager.current
    val latestOnEditReading by rememberUpdatedState(onEditReading)
    val clipboard = remember(systemClipboard) { SelectionClipboard(systemClipboard) }
    val toolbar = remember(view, clipboard) {
        ReadingTextToolbar(view) { copy -> clipboard.capture(copy)?.let { latestOnEditReading(it) } }
    }
    DisposableEffect(toolbar) { onDispose { toolbar.hide() } }
    CompositionLocalProvider(LocalTextToolbar provides toolbar, LocalClipboardManager provides clipboard) {
        SelectionContainer(content = content)
    }
}

/**
 * Khay nhớ tạm cho phép lấy chữ đang chọn mà không ghi vào khay của máy. Compose chỉ đưa chữ đang chọn ra ngoài qua
 * lệnh sao chép.
 *
 * @param system Khay nhớ tạm của máy.
 */
internal class SelectionClipboard(private val system: ClipboardManager) : ClipboardManager by system {
    private var isCapturing = false
    private var captured: String? = null

    override fun setText(annotatedString: AnnotatedString) {
        if (isCapturing) captured = annotatedString.text else system.setText(annotatedString)
    }

    /**
     * Chạy lệnh sao chép và giữ lại chữ thay vì ghi vào khay của máy.
     *
     * @param copy Lệnh sao chép của vùng chọn.
     * @return Dòng đầu tiên có chữ trong vùng chọn, hoặc `null` khi không có chữ.
     */
    fun capture(copy: () -> Unit): String? {
        isCapturing = true
        captured = null
        try {
            copy()
        } finally {
            isCapturing = false
        }
        // Giọng đọc xử lý từng câu nên từ gốc vắt qua hai dòng không bao giờ khớp.
        return captured?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }
    }
}

/**
 * Thanh nổi trên vùng chọn chữ.
 *
 * @param view View chứa nội dung.
 * @param onEditReading Nhận lệnh sao chép của vùng chọn khi bấm Sửa cách đọc.
 */
private class ReadingTextToolbar(
    private val view: View,
    private val onEditReading: (copy: () -> Unit) -> Unit
) : TextToolbar {
    private var actionMode: ActionMode? = null
    private var area = Rect.Zero
    private var copy: (() -> Unit)? = null

    override val status: TextToolbarStatus
        get() = if (actionMode == null) TextToolbarStatus.Hidden else TextToolbarStatus.Shown

    override fun showMenu(
        rect: Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?
    ) {
        area = rect
        copy = onCopyRequested
        val shown = actionMode
        if (shown == null) {
            actionMode = view.startActionMode(callback, ActionMode.TYPE_FLOATING)
        } else {
            shown.invalidateContentRect()
        }
    }

    override fun hide() {
        actionMode?.finish()
        actionMode = null
    }

    private val callback = object : ActionMode.Callback2() {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            menu.add(Menu.NONE, COPY_ID, 0, android.R.string.copy).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            menu.add(Menu.NONE, EDIT_ID, 1, R.string.online_chapter_edit_reading)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            return true
        }

        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            val copySelection = copy
            when {
                copySelection == null -> Unit
                item.itemId == EDIT_ID -> onEditReading(copySelection)
                else -> copySelection()
            }
            mode.finish()
            return true
        }

        override fun onDestroyActionMode(mode: ActionMode) {
            actionMode = null
        }

        override fun onGetContentRect(mode: ActionMode, view: View, outRect: android.graphics.Rect) =
            outRect.set(area.left.toInt(), area.top.toInt(), area.right.toInt(), area.bottom.toInt())
    }

    private companion object {
        const val COPY_ID = 1
        const val EDIT_ID = 2
    }
}
