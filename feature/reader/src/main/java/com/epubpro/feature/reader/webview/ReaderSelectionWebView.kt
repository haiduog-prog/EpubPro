package com.epubpro.feature.reader.webview

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.view.ActionMode
import android.view.Menu
import android.view.HapticFeedbackConstants
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.webkit.WebView
import com.epubpro.core.designsystem.R
import org.json.JSONTokener

private const val FILTER_SELECTION_MENU_ITEM_ID = 0x45504601
private const val HIGHLIGHT_SELECTION_MENU_ITEM_ID = 0x45504602
private const val LISTEN_SELECTION_MENU_ITEM_ID = 0x45504603
private const val IDENTIFY_SELECTION_MENU_ITEM_ID = 0x45504604
private const val ASK_SELECTION_MENU_ITEM_ID = 0x45504605

/** Kéo quá mép chừng này thì hiện gợi ý chuyển chương. */
private const val PULL_HINT_DISTANCE_DP = 32f

/** Kéo quá mép chừng này rồi thả tay thì chuyển chương. */
private const val PULL_TRIGGER_DISTANCE_DP = 120f

/** Sai số khi so vị trí cuộn với mép trang, do WebView làm tròn pixel. */
private const val SCROLL_EDGE_TOLERANCE_DP = 2f

/**
 * WebView của màn đọc có thêm action của EpubPro vào thanh công cụ chọn văn bản hệ thống.
 *
 * @param context Context dùng để khởi tạo WebView.
 * @param attrs Thuộc tính XML tùy chọn khi View được inflate.
 */
internal class ReaderSelectionWebView(
    context: Context,
    attrs: AttributeSet? = null
) : WebView(context, attrs) {

    /** Callback nhận đoạn văn bản người dùng chọn để mở hộp thoại thay thế từ ngữ. */
    var onOpenReplaceDialog: (String) -> Unit = {}

    /** Callback tương thích cho việc thêm selection vào bộ lọc. */
    var onAddSelectionToFilter: (String) -> Unit
        get() = onOpenReplaceDialog
        set(value) {
            onOpenReplaceDialog = value
        }

    /** Lưu vùng chọn thành đoạn đã tô; nhận `null` khi không định vị được vùng chọn trong chương. */
    var onHighlightSelection: (ReaderTextSelection?) -> Unit = {}

    /** Bắt đầu nghe từ câu chứa chữ đầu tiên được chọn; nhận `null` khi không định vị được. */
    var onListenFromSelection: (ReaderTextSelection?) -> Unit = {}

    /** Tra nhân vật trong chữ được chọn; vùng chọn là `null` khi không định vị được. */
    var onIdentifyCharacter: (selectedText: String, selection: ReaderTextSelection?) -> Unit = { _, _ -> }

    /** Hỏi về đoạn được chọn; vùng chọn là `null` khi không định vị được. */
    var onAskAboutSelection: (selectedText: String, selection: ReaderTextSelection?) -> Unit = { _, _ -> }

    /** Cho phép kéo quá mép để chuyển chương. Chỉ bật khi cuộn dọc và trang đã dựng xong. */
    var isChapterPullEnabled: () -> Boolean = { false }

    /** Báo trạng thái kéo để hiện gợi ý; `null` khi không còn kéo. */
    var onChapterPullChanged: (ChapterPull?) -> Unit = {}

    /** Người đọc đã kéo đủ xa rồi thả tay. */
    var onChapterPulled: (ChapterTransitionDirection) -> Unit = {}

    /** Ngón tay vừa đặt lên (`true`) hoặc rời khỏi trang (`false`). */
    var onTouchHeldChanged: (isHeld: Boolean) -> Unit = {}

    private val chapterPullDetector = resources.displayMetrics.density.let { density ->
        ChapterPullDetector(
            touchSlopPx = ViewConfiguration.get(context).scaledTouchSlop.toFloat(),
            hintDistancePx = PULL_HINT_DISTANCE_DP * density,
            triggerDistancePx = PULL_TRIGGER_DISTANCE_DP * density,
            longPressTimeoutMs = ViewConfiguration.getLongPressTimeout().toLong()
        )
    }

    /**
     * Theo dõi cử chỉ kéo quá mép và việc giữ ngón tay song song với việc cuộn của WebView.
     *
     * Làm ở đây thay vì trong JS vì WebView gửi `touchcancel` cho trang ngay khi nó bắt đầu cuộn.
     *
     * @param event Sự kiện chạm.
     * @return Kết quả xử lý của WebView.
     */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> onTouchHeldChanged(true)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> onTouchHeldChanged(false)
        }
        val released = trackChapterPull(event)
        val isHandled = super.onTouchEvent(event)
        released?.let(onChapterPulled)
        return isHandled
    }

    /**
     * Đưa sự kiện chạm qua [chapterPullDetector] và báo khi trạng thái kéo đổi.
     *
     * @param event Sự kiện chạm.
     * @return Hướng chuyển chương nếu vừa thả tay sau khi kéo đủ xa, ngược lại `null`.
     */
    private fun trackChapterPull(event: MotionEvent): ChapterTransitionDirection? {
        val pullBefore = chapterPullDetector.pull
        var released: ChapterTransitionDirection? = null
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> if (isChapterPullEnabled()) {
                val tolerance = SCROLL_EDGE_TOLERANCE_DP * resources.displayMetrics.density
                val offset = computeVerticalScrollOffset()
                val maxOffset = computeVerticalScrollRange() - computeVerticalScrollExtent()
                chapterPullDetector.onDown(
                    x = event.x,
                    y = event.y,
                    timeMs = event.eventTime,
                    isAtTop = offset <= tolerance,
                    isAtBottom = maxOffset - offset <= tolerance
                )
            } else {
                chapterPullDetector.cancel()
            }
            MotionEvent.ACTION_MOVE -> chapterPullDetector.onMove(event.x, event.y, event.eventTime)
            MotionEvent.ACTION_UP -> released = chapterPullDetector.onUp()
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> chapterPullDetector.cancel()
        }
        val pull = chapterPullDetector.pull
        if (pull != pullBefore) {
            if (pull?.isReady == true) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onChapterPullChanged(pull)
        }
        return released
    }

    /**
     * Bọc callback ActionMode mặc định để giữ nguyên các action hệ thống và bổ sung action thay thế.
     *
     * @param callback Callback ActionMode do WebView cung cấp.
     * @return ActionMode đã được khởi tạo hoặc `null` nếu WebView từ chối tạo.
     */
    override fun startActionMode(callback: ActionMode.Callback): ActionMode? =
        super.startActionMode(SelectionActionModeCallback(callback))

    /**
     * Bọc callback ActionMode có type để hỗ trợ floating toolbar trên Android hiện đại.
     *
     * @param callback Callback ActionMode do WebView cung cấp.
     * @param type Loại ActionMode cần khởi tạo.
     * @return ActionMode đã được khởi tạo hoặc `null` nếu WebView từ chối tạo.
     */
    override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? =
        super.startActionMode(SelectionActionModeCallback(callback), type)

    /**
     * Đọc selection hiện tại trong DOM rồi chuyển văn bản hợp lệ về callback của màn đọc.
     *
     * @param actionMode ActionMode cần đóng sau khi đã đọc selection.
     */
    private fun addCurrentSelectionToFilter(actionMode: ActionMode) {
        evaluateJavascript(SELECTED_TEXT_JAVASCRIPT) { encodedText ->
            decodeSelectedText(encodedText)
                .takeIf(String::isNotBlank)
                ?.let(onOpenReplaceDialog)
            actionMode.finish()
        }
    }

    /**
     * Hỏi trang vùng đang chọn nằm ở đâu trong chương rồi đóng thanh chọn chữ.
     *
     * @param actionMode ActionMode cần đóng sau khi đã đọc vùng chọn.
     * @param onDescribed Nhận vùng chọn, hoặc `null` nếu trang không định vị được.
     */
    private fun describeSelection(actionMode: ActionMode, onDescribed: (ReaderTextSelection?) -> Unit) {
        evaluateJavascript(DESCRIBE_SELECTION_JAVASCRIPT) { encodedSelection ->
            onDescribed(ReaderTextSelection.fromJson(decodeSelectedText(encodedSelection)))
            actionMode.finish()
        }
    }

    /**
     * Đọc cả chữ được chọn lẫn vị trí của nó, để vẫn tra được tên khi không định vị được vùng chọn.
     *
     * @param actionMode ActionMode cần đóng sau khi đã đọc vùng chọn.
     * @param onRead Nhận chữ được chọn và vùng chọn.
     */
    private fun readSelection(actionMode: ActionMode, onRead: (String, ReaderTextSelection?) -> Unit) {
        evaluateJavascript(SELECTED_TEXT_JAVASCRIPT) { encodedText ->
            val selectedText = decodeSelectedText(encodedText)
            describeSelection(actionMode) { onRead(selectedText, it) }
        }
    }

    /**
     * Giải mã chuỗi JSON do [evaluateJavascript] trả về thành văn bản thuần.
     *
     * @param encodedText Giá trị JSON được WebView trả về.
     * @return Văn bản selection đã loại bỏ khoảng trắng ở hai đầu, hoặc chuỗi rỗng khi không hợp lệ.
     */
    private fun decodeSelectedText(encodedText: String?): String =
        runCatching { JSONTokener(encodedText.orEmpty()).nextValue() as? String }
            .getOrNull()
            .orEmpty()
            .trim()

    /** Callback ủy quyền cho WebView và chèn thêm action thay thế từ ngữ của EpubPro. */
    private inner class SelectionActionModeCallback(
        private val delegate: ActionMode.Callback
    ) : ActionMode.Callback2() {

        /**
         * Cho delegate khởi tạo ActionMode rồi thêm action thay thế vào menu vừa tạo.
         *
         * @param mode ActionMode hiện tại.
         * @param menu Menu chọn văn bản cần bổ sung action.
         * @return Kết quả khởi tạo ActionMode từ delegate.
         */
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            val created = delegate.onCreateActionMode(mode, menu)
            if (created) addReaderMenuItems(menu)
            return created
        }

        /**
         * Đồng bộ thay đổi menu của delegate và khôi phục action thay thế nếu WebView dựng lại menu.
         *
         * @param mode ActionMode hiện tại.
         * @param menu Menu chọn văn bản đang được chuẩn bị.
         * @return `true` khi delegate hoặc EpubPro đã thay đổi menu.
         */
        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
            val prepared = delegate.onPrepareActionMode(mode, menu)
            return addReaderMenuItems(menu) || prepared
        }

        /**
         * Xử lý action thay thế của EpubPro và chuyển các action hệ thống về delegate gốc.
         *
         * @param mode ActionMode hiện tại.
         * @param item MenuItem vừa được người dùng chọn.
         * @return `true` khi action đã được xử lý.
         */
        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            when (item.itemId) {
                HIGHLIGHT_SELECTION_MENU_ITEM_ID -> describeSelection(mode) { onHighlightSelection(it) }
                LISTEN_SELECTION_MENU_ITEM_ID -> describeSelection(mode) { onListenFromSelection(it) }
                IDENTIFY_SELECTION_MENU_ITEM_ID -> readSelection(mode) { text, selection ->
                    onIdentifyCharacter(text, selection)
                }
                ASK_SELECTION_MENU_ITEM_ID -> readSelection(mode) { text, selection ->
                    onAskAboutSelection(text, selection)
                }
                FILTER_SELECTION_MENU_ITEM_ID -> addCurrentSelectionToFilter(mode)
                else -> return delegate.onActionItemClicked(mode, item)
            }
            return true
        }

        /**
         * Chuyển sự kiện kết thúc ActionMode về delegate gốc để WebView dọn selection đúng cách.
         *
         * @param mode ActionMode vừa kết thúc.
         */
        override fun onDestroyActionMode(mode: ActionMode) {
            delegate.onDestroyActionMode(mode)
        }

        /**
         * Giữ nguyên vùng neo floating toolbar do Callback2 gốc của WebView cung cấp.
         *
         * @param mode ActionMode hiện tại.
         * @param view View đang sở hữu selection.
         * @param outRect Rect đích nhận vùng nội dung selection.
         */
        override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
            val callback2 = delegate as? ActionMode.Callback2
            if (callback2 != null) {
                callback2.onGetContentRect(mode, view, outRect)
            } else {
                super.onGetContentRect(mode, view, outRect)
            }
        }

        /**
         * Thêm các action của Reader (tô sáng, nghe từ đây, tra nhân vật, hỏi, thay thế) nếu menu chưa có.
         *
         * @param menu Menu ActionMode hiện tại.
         * @return `true` khi menu vừa được thay đổi.
         */
        private fun addReaderMenuItems(menu: Menu): Boolean {
            if (menu.findItem(FILTER_SELECTION_MENU_ITEM_ID) != null) return false

            listOf(
                HIGHLIGHT_SELECTION_MENU_ITEM_ID to R.string.reader_action_highlight,
                LISTEN_SELECTION_MENU_ITEM_ID to R.string.reader_action_tts_read,
                IDENTIFY_SELECTION_MENU_ITEM_ID to R.string.reader_action_who,
                ASK_SELECTION_MENU_ITEM_ID to R.string.reader_action_ask,
                FILTER_SELECTION_MENU_ITEM_ID to R.string.reader_action_replace
            ).forEach { (itemId, titleRes) ->
                menu.add(Menu.NONE, itemId, Menu.NONE, titleRes)
                    .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            }
            return true
        }
    }

    private companion object {
        const val SELECTED_TEXT_JAVASCRIPT =
            "(function(){var selection=window.getSelection();return selection ? selection.toString() : '';})()"

        const val DESCRIBE_SELECTION_JAVASCRIPT =
            "(typeof epubproDescribeSelection === 'function') ? epubproDescribeSelection() : ''"
    }
}
