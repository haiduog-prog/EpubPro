package com.epubpro.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.automirrored.filled.Help
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardDoubleArrowDown
import androidx.compose.material.icons.filled.KeyboardDoubleArrowRight
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R

/**
 * Thanh trên của Reader. Tách khỏi [ReaderScreen] và chỉ nhận đúng phần nó hiện, để lúc thanh trượt vào nội dung chỉ
 * dựng một lần thay vì dựng lại ở từng bước của hiệu ứng.
 *
 * @param title Tên sách, `null` khi chưa tải xong.
 * @param isAiActive `true` khi đang đọc bản AI hoặc AI đang xử lý, nút AI được tô.
 * @param isListening `true` khi đang nghe, nút tai nghe được tô.
 * @param isBookmarked `true` khi trang đang đọc có dấu trang.
 * @param isWebNovel `true` thì menu có mục tải thêm chương từ web.
 * @param isLoadingMoreChapters `true` khi đang tải thêm chương, mục đó bị khóa.
 * @param isHorizontal `true` khi đọc kiểu lật ngang, lúc đó tự cuộn là tự lật trang.
 * @param isAutoScrollOn `true` khi tự cuộn đang bật, mục trong menu đổi thành tắt.
 * @param containerColor Màu nền thanh.
 * @param contentColor Màu chữ và biểu tượng.
 * @param accentColor Màu nhấn theo giao diện đọc.
 * @param onNavigateBack Rời Reader.
 * @param onAiClick Mở bảng AI thuần Việt.
 * @param onListenClick Mở màn nghe hoặc phần thiết lập giọng đọc.
 * @param onBookmarkClick Lưu hoặc bỏ dấu trang của trang này.
 * @param onTocClick Mở mục lục.
 * @param onSearchClick Mở tìm kiếm trong sách.
 * @param onRecapClick Mở phần nhắc lại truyện đã đọc.
 * @param issueCount Số chỗ có vẻ lỗi chưa xem của file truyện.
 * @param onAskClick Mở bảng hỏi về truyện.
 * @param onCheckClick Mở bảng soát lỗi truyện.
 * @param onSuggestionsClick Mở bảng gợi ý lọc dòng rác của sách.
 * @param onBookBibleClick Mở hồ sơ Book Bible.
 * @param onLoadMoreChaptersClick Tải thêm chương của truyện web.
 * @param onConvertClick Mở bảng convert Hán-Việt.
 * @param onAutoScrollClick Bật hoặc tắt tự cuộn.
 * @param onDisplaySettingsClick Mở cài đặt hiển thị.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderTopBar(
    title: String?,
    isAiActive: Boolean,
    isListening: Boolean,
    isBookmarked: Boolean,
    isWebNovel: Boolean,
    isLoadingMoreChapters: Boolean,
    isHorizontal: Boolean,
    isAutoScrollOn: Boolean,
    containerColor: Color,
    contentColor: Color,
    accentColor: Color,
    onNavigateBack: () -> Unit,
    onAiClick: () -> Unit,
    onListenClick: () -> Unit,
    onBookmarkClick: () -> Unit,
    onTocClick: () -> Unit,
    onSearchClick: () -> Unit,
    onRecapClick: () -> Unit,
    issueCount: Int,
    onAskClick: () -> Unit,
    onCheckClick: () -> Unit,
    onSuggestionsClick: () -> Unit,
    onBookBibleClick: () -> Unit,
    onLoadMoreChaptersClick: () -> Unit,
    onConvertClick: () -> Unit,
    onAutoScrollClick: () -> Unit,
    onDisplaySettingsClick: () -> Unit
) {
    TopAppBar(
        windowInsets = WindowInsets.statusBars,
        title = {
            Text(
                text = title ?: stringResource(R.string.reader_loading),
                // Năm nút bên phải chỉ chừa chỗ hẹp nên tên truyện cần hai dòng chữ nhỏ.
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
        },
        navigationIcon = {
            IconButton(onClick = onNavigateBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
            }
        },
        actions = {
            ToggleAction(
                icon = Icons.Default.AutoAwesome,
                description = stringResource(R.string.reader_action_ai_polish),
                isActive = isAiActive,
                contentColor = contentColor,
                accentColor = accentColor,
                onClick = onAiClick
            )
            ToggleAction(
                icon = Icons.Default.Headset,
                description = stringResource(R.string.reader_tts),
                isActive = isListening,
                contentColor = contentColor,
                accentColor = accentColor,
                onClick = onListenClick
            )
            IconButton(onClick = onBookmarkClick) {
                Icon(
                    imageVector = if (isBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                    contentDescription = stringResource(
                        if (isBookmarked) R.string.reader_remove_bookmark else R.string.reader_save_bookmark
                    ),
                    tint = if (isBookmarked) accentColor else contentColor
                )
            }
            IconButton(onClick = onTocClick) {
                Icon(Icons.AutoMirrored.Filled.List, contentDescription = stringResource(R.string.reader_toc))
            }
            ReaderOverflowMenu(
                isWebNovel = isWebNovel,
                isLoadingMoreChapters = isLoadingMoreChapters,
                isHorizontal = isHorizontal,
                isAutoScrollOn = isAutoScrollOn,
                onSearchClick = onSearchClick,
                onRecapClick = onRecapClick,
                issueCount = issueCount,
                onAskClick = onAskClick,
                onCheckClick = onCheckClick,
                onSuggestionsClick = onSuggestionsClick,
                onBookBibleClick = onBookBibleClick,
                onLoadMoreChaptersClick = onLoadMoreChaptersClick,
                onConvertClick = onConvertClick,
                onAutoScrollClick = onAutoScrollClick,
                onDisplaySettingsClick = onDisplaySettingsClick
            )
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = containerColor,
            titleContentColor = contentColor,
            actionIconContentColor = contentColor,
            navigationIconContentColor = contentColor
        )
    )
}

/**
 * Nút của thanh trên có nền tô nhẹ khi chức năng của nó đang chạy.
 *
 * @param icon Biểu tượng.
 * @param description Mô tả cho trình đọc màn hình.
 * @param isActive `true` khi chức năng đang chạy.
 * @param contentColor Màu biểu tượng lúc bình thường.
 * @param accentColor Màu biểu tượng và nền khi đang chạy.
 * @param onClick Việc cần làm khi bấm.
 */
@Composable
private fun ToggleAction(
    icon: ImageVector,
    description: String,
    isActive: Boolean,
    contentColor: Color,
    accentColor: Color,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = if (isActive) accentColor.copy(alpha = 0.16f) else Color.Transparent
        )
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = if (isActive) accentColor else contentColor
        )
    }
}

/**
 * Nút ba chấm và menu các việc ít dùng hơn.
 *
 * @param isWebNovel `true` thì có mục tải thêm chương từ web.
 * @param isLoadingMoreChapters `true` khi đang tải thêm chương, mục đó bị khóa.
 * @param isHorizontal `true` khi đọc kiểu lật ngang.
 * @param isAutoScrollOn `true` khi tự cuộn đang bật.
 * @param onSearchClick Mở tìm kiếm trong sách.
 * @param onRecapClick Mở phần nhắc lại truyện đã đọc.
 * @param issueCount Số chỗ có vẻ lỗi chưa xem của file truyện.
 * @param onAskClick Mở bảng hỏi về truyện.
 * @param onCheckClick Mở bảng soát lỗi truyện.
 * @param onSuggestionsClick Mở bảng gợi ý lọc dòng rác của sách.
 * @param onBookBibleClick Mở hồ sơ Book Bible.
 * @param onLoadMoreChaptersClick Tải thêm chương của truyện web.
 * @param onConvertClick Mở bảng convert Hán-Việt.
 * @param onAutoScrollClick Bật hoặc tắt tự cuộn.
 * @param onDisplaySettingsClick Mở cài đặt hiển thị.
 */
@Composable
private fun ReaderOverflowMenu(
    isWebNovel: Boolean,
    isLoadingMoreChapters: Boolean,
    isHorizontal: Boolean,
    isAutoScrollOn: Boolean,
    onSearchClick: () -> Unit,
    onRecapClick: () -> Unit,
    issueCount: Int,
    onAskClick: () -> Unit,
    onCheckClick: () -> Unit,
    onSuggestionsClick: () -> Unit,
    onBookBibleClick: () -> Unit,
    onLoadMoreChaptersClick: () -> Unit,
    onConvertClick: () -> Unit,
    onAutoScrollClick: () -> Unit,
    onDisplaySettingsClick: () -> Unit
) {
    var isExpanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { isExpanded = true }) {
            Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.reader_more_options))
        }
        DropdownMenu(expanded = isExpanded, onDismissRequest = { isExpanded = false }) {
            val closeMenu = { isExpanded = false }
            MenuAction(Icons.Default.Search, stringResource(R.string.reader_search_in_book), closeMenu, onSearchClick)
            MenuAction(Icons.Default.History, stringResource(R.string.reader_recap_title), closeMenu, onRecapClick)
            MenuAction(
                Icons.AutoMirrored.Filled.Help,
                stringResource(R.string.reader_ask_title),
                closeMenu,
                onAskClick
            )
            MenuAction(
                Icons.AutoMirrored.Filled.FactCheck,
                if (issueCount > 0) {
                    stringResource(R.string.reader_check_menu_count, issueCount)
                } else {
                    stringResource(R.string.reader_check_title)
                },
                closeMenu,
                onCheckClick
            )
            MenuAction(
                Icons.Default.Lightbulb,
                stringResource(R.string.reader_suggest_title),
                closeMenu,
                onSuggestionsClick
            )
            MenuAction(
                Icons.Outlined.AutoStories,
                stringResource(R.string.book_bible_menu_action),
                closeMenu,
                onBookBibleClick
            )
            if (isWebNovel) {
                MenuAction(
                    icon = Icons.Default.CloudDownload,
                    label = stringResource(
                        if (isLoadingMoreChapters) R.string.reader_web_chapters_loading else R.string.reader_web_load_more
                    ),
                    closeMenu = closeMenu,
                    onClick = onLoadMoreChaptersClick,
                    isEnabled = !isLoadingMoreChapters
                )
            }
            MenuAction(
                Icons.Default.Translate,
                stringResource(R.string.convert_menu_action),
                closeMenu,
                onConvertClick
            )
            MenuAction(
                if (isHorizontal) Icons.Default.KeyboardDoubleArrowRight else Icons.Default.KeyboardDoubleArrowDown,
                stringResource(
                    when {
                        isHorizontal && isAutoScrollOn -> R.string.reader_auto_page_turn_off
                        isHorizontal -> R.string.reader_auto_page_turn
                        isAutoScrollOn -> R.string.reader_auto_scroll_off
                        else -> R.string.reader_auto_scroll
                    }
                ),
                closeMenu,
                onAutoScrollClick
            )
            MenuAction(
                Icons.Default.FormatSize,
                stringResource(R.string.reader_display_settings),
                closeMenu,
                onDisplaySettingsClick
            )
        }
    }
}

/**
 * Một mục của [ReaderOverflowMenu]: đóng menu rồi mới làm việc được chọn.
 *
 * @param icon Biểu tượng.
 * @param label Tên việc.
 * @param closeMenu Đóng menu.
 * @param onClick Việc cần làm.
 * @param isEnabled `false` thì khóa mục.
 */
@Composable
private fun MenuAction(
    icon: ImageVector,
    label: String,
    closeMenu: () -> Unit,
    onClick: () -> Unit,
    isEnabled: Boolean = true
) {
    DropdownMenuItem(
        text = { Text(label) },
        leadingIcon = { Icon(icon, contentDescription = null) },
        enabled = isEnabled,
        onClick = {
            closeMenu()
            onClick()
        }
    )
}

/**
 * Thanh dưới của Reader: lối quay về chỗ vừa đọc, tiến độ, nút chuyển chương và thanh kéo trang. Tách khỏi
 * [ReaderScreen] vì cùng lý do với [ReaderTopBar].
 *
 * @param liveState Trạng thái Reader đổi theo từng trang, chỉ dòng tiến độ và thanh kéo đọc nó.
 * @param minutesLeft Số phút còn lại của chương.
 * @param chapterNumber Số chương hiện cho người đọc.
 * @param returnChapterNumber Số chương của chỗ vừa đọc trước khi nhảy, `null` thì không hiện lối quay về.
 * @param showProgress `true` thì hiện dòng tiến độ.
 * @param hasPreviousChapter `false` thì khóa nút chương trước.
 * @param hasNextChapter `false` thì khóa nút chương sau.
 * @param containerColor Màu nền thanh.
 * @param contentColor Màu chữ và biểu tượng.
 * @param accentColor Màu nhấn theo giao diện đọc.
 * @param onReturnClick Quay về chỗ vừa đọc.
 * @param onPreviousChapter Về chương trước.
 * @param onNextChapter Sang chương sau.
 * @param onJumpStarted Bắt đầu kéo thanh trang.
 * @param onPageChange Kéo sang một trang khác.
 * @param onJumpFinished Thả tay khỏi thanh trang.
 */
@Composable
internal fun ReaderBottomBar(
    liveState: State<ReaderUiState>,
    minutesLeft: State<Int?>,
    chapterNumber: Int,
    returnChapterNumber: Int?,
    showProgress: Boolean,
    hasPreviousChapter: Boolean,
    hasNextChapter: Boolean,
    containerColor: Color,
    contentColor: Color,
    accentColor: Color,
    onReturnClick: () -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onJumpStarted: () -> Unit,
    onPageChange: (page: Int) -> Unit,
    onJumpFinished: (page: Int) -> Unit
) {
    Surface(
        color = containerColor,
        contentColor = contentColor,
        tonalElevation = 8.dp,
        shadowElevation = 4.dp,
        modifier = Modifier.navigationBarsPadding()
    ) {
        Column {
            if (returnChapterNumber != null) {
                ReturnPointBar(chapterNumber = returnChapterNumber, accentColor = accentColor, onClick = onReturnClick)
            }
            if (showProgress) {
                ReaderProgressText(
                    liveState = liveState,
                    minutesLeft = minutesLeft,
                    chapterNumber = chapterNumber,
                    showChapterWithPage = true,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onPreviousChapter, enabled = hasPreviousChapter) {
                    Icon(
                        Icons.AutoMirrored.Filled.NavigateBefore,
                        contentDescription = stringResource(R.string.reader_prev_chapter)
                    )
                }
                ReaderPageSlider(
                    liveState = liveState,
                    accentColor = accentColor,
                    trackColor = contentColor.copy(alpha = 0.2f),
                    onJumpStarted = onJumpStarted,
                    onPageChange = onPageChange,
                    onJumpFinished = onJumpFinished,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                )
                IconButton(onClick = onNextChapter, enabled = hasNextChapter) {
                    Icon(
                        Icons.AutoMirrored.Filled.NavigateNext,
                        contentDescription = stringResource(R.string.reader_next_chapter)
                    )
                }
            }
        }
    }
}

/**
 * Dòng mời quay về chỗ đang đọc sau khi nhảy bằng mục lục hoặc tìm kiếm, nằm trên thanh dưới của Reader.
 *
 * @param chapterNumber Số chương của chỗ vừa đọc.
 * @param accentColor Màu nhấn theo giao diện đọc.
 * @param onClick Gọi khi người đọc muốn quay về.
 */
@Composable
private fun ReturnPointBar(chapterNumber: Int, accentColor: Color, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        colors = ButtonDefaults.textButtonColors(contentColor = accentColor),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
    ) {
        Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text(stringResource(R.string.reader_return_point, chapterNumber))
    }
}
