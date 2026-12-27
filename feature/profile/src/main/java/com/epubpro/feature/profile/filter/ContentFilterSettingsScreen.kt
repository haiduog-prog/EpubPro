package com.epubpro.feature.profile.filter

import android.content.ActivityNotFoundException
import android.content.res.Configuration
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.theme.EpubProTheme
import com.epubpro.core.reader.filter.DuplicateRuleNotice
import com.epubpro.domain.model.BookTextQuery
import com.epubpro.domain.model.ContentFilterRule
import com.epubpro.domain.model.OnlineBookId
import com.epubpro.domain.model.isJavaScriptCompatibleRegex
import com.epubpro.domain.model.matchesSameAs

/**
 * Màn hình quản lý Cài đặt Lọc & Thay thế nội dung.
 *
 * @param onNavigateBack Callback khi bấm quay lại.
 * @param viewModel ViewModel quản lý trạng thái màn hình.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContentFilterSettingsScreen(
    onNavigateBack: () -> Unit,
    viewModel: ContentFilterSettingsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var query by rememberSaveable { mutableStateOf("") }
    val rules = uiState.preferences.rules
    val shownRules = remember(rules, uiState.bookTitles, query) { rules.matching(query, uiState.bookTitles) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(PRONUNCIATION_MIME_TYPE)
    ) { uri -> uri?.let(viewModel::exportPronunciations) }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(viewModel::importPronunciations) }

    LaunchedEffect(uiState.notice) {
        val notice = uiState.notice ?: return@LaunchedEffect
        snackbar.showSnackbar(context.getString(notice.res, *notice.args.toTypedArray()), duration = SnackbarDuration.Long)
        viewModel.onNoticeShown()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.content_filter_screen_title),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.content_filter_action_back)
                        )
                    }
                },
                actions = {
                    PronunciationFileMenu(
                        canExport = rules.any { it.isSpeechOnly },
                        onExport = {
                            try {
                                exportLauncher.launch(PRONUNCIATION_FILE_NAME)
                            } catch (_: ActivityNotFoundException) {
                                viewModel.onNoFilePicker()
                            }
                        },
                        onImport = {
                            try {
                                importLauncher.launch(PRONUNCIATION_OPEN_TYPES)
                            } catch (_: ActivityNotFoundException) {
                                viewModel.onNoFilePicker()
                            }
                        }
                    )
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Đang tìm thì chỉ còn ô tìm và kết quả: danh sách ngắn lại sẽ cuộn ô tìm xuống dưới bàn phím.
            if (query.isEmpty()) {
                // Master Switch Toggle
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant
                        ),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        MasterSwitchRow(
                            icon = Icons.Default.FilterAlt,
                            title = stringResource(R.string.content_filter_master_title),
                            description = stringResource(R.string.content_filter_master_desc),
                            checked = uiState.preferences.isFilterEnabled,
                            onCheckedChange = viewModel::onToggleFilter
                        )
                        MasterSwitchRow(
                            icon = Icons.Default.RecordVoiceOver,
                            title = stringResource(R.string.content_filter_pronunciation_title),
                            description = stringResource(R.string.content_filter_pronunciation_desc),
                            checked = uiState.preferences.isPronunciationEnabled,
                            onCheckedChange = viewModel::onTogglePronunciation
                        )
                    }
                }

                // Input Section to add new rule
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.content_filter_add_title),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp
                            )

                            OutlinedTextField(
                                value = uiState.newPatternInput,
                                onValueChange = viewModel::onPatternInputChanged,
                                label = { Text(stringResource(R.string.content_filter_pattern_label)) },
                                placeholder = { Text(stringResource(R.string.content_filter_pattern_placeholder)) },
                                isError = uiState.errorMessage != null,
                                supportingText = uiState.errorMessage?.let { error ->
                                    { Text(text = error, color = MaterialTheme.colorScheme.error) }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp)
                            )

                            OutlinedTextField(
                                value = uiState.newReplacementInput,
                                onValueChange = viewModel::onReplacementInputChanged,
                                label = { Text(stringResource(R.string.replace_text_replacement_label)) },
                                placeholder = { ReplacementPlaceholder(uiState.isSpeechOnly) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp)
                            )

                            SpeechOnlySwitchRow(
                                checked = uiState.isSpeechOnly,
                                onCheckedChange = viewModel::onSpeechOnlyChanged
                            )

                            MatchOptionRows(
                                isCaseSensitive = uiState.isCaseSensitive,
                                onCaseSensitiveChange = viewModel::onCaseSensitiveChanged,
                                isWholeParagraph = uiState.isWholeParagraph,
                                onWholeParagraphChange = viewModel::onWholeParagraphChanged
                            )

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = stringResource(R.string.replace_text_regex_label),
                                    fontSize = 14.sp
                                )
                                Switch(
                                    checked = uiState.isRegexMode,
                                    onCheckedChange = viewModel::onRegexModeChanged
                                )
                            }

                            uiState.duplicateRule?.let { DuplicateRuleNotice(it) }

                            Button(
                                onClick = viewModel::onAddRule,
                                enabled = uiState.newPatternInput.isNotBlank() && uiState.errorMessage == null,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.content_filter_add_button),
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }

            // Rules List Header
            item(key = "header") {
                Text(
                    text = stringResource(R.string.content_filter_list_title, uiState.preferences.rules.size),
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            if (rules.size > SEARCH_MIN_RULES || query.isNotEmpty()) {
                item(key = "search") { RuleSearchField(query = query, onQueryChange = { query = it }) }
            }

            // Empty state
            if (shownRules.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(
                                if (rules.isEmpty()) R.string.content_filter_empty_list
                                else R.string.content_filter_search_empty
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 14.sp
                        )
                    }
                }
            }

            // Active Rules Items
            items(
                items = shownRules,
                key = { it.id }
            ) { rule ->
                RuleItemRow(
                    rule = rule,
                    bookTitle = rule.bookId?.let(uiState.bookTitles::get),
                    onToggle = { viewModel.onToggleRule(rule.id) },
                    onDelete = { viewModel.onDeleteRule(rule.id) },
                    onEdit = { viewModel.onStartEditRule(rule) }
                )
            }
        }
    }

    // BottomSheet chỉnh sửa quy tắc
    uiState.editingRule?.let { ruleToEdit ->
        EditFilterRuleBottomSheet(
            rule = ruleToEdit,
            bookTitle = ruleToEdit.bookId?.let(uiState.bookTitles::get),
            findOther = { edited -> rules.firstOrNull { it.id != ruleToEdit.id && it.matchesSameAs(edited) } },
            onDismiss = viewModel::onDismissEditRule,
            onSaveRule = { edited ->
                viewModel.onSaveEditedRule(
                    ruleToEdit.id,
                    edited.pattern,
                    edited.replacement,
                    edited.isRegex,
                    edited.isSpeechOnly,
                    edited.isCaseSensitive,
                    edited.isWholeParagraph,
                    isBookOnly = edited.bookId != null
                )
            }
        )
    }
}

/** Kiểu file khi xuất từ điển phát âm. */
private const val PRONUNCIATION_MIME_TYPE = "application/json"

/** Tên file gợi ý khi xuất. */
private const val PRONUNCIATION_FILE_NAME = "epubpro-phat-am.json"

/** Kiểu file nhận khi nhập. Nhiều trình quản lý file báo sai kiểu nên nhận mọi file, đọc xong mới kiểm tra. */
private val PRONUNCIATION_OPEN_TYPES = arrayOf("*/*")

/** Ít quy tắc hơn mức này thì nhìn là thấy, không cần ô tìm. */
private const val SEARCH_MIN_RULES = 5

/**
 * Lọc quy tắc theo từ gốc, chữ thay thế hoặc tên sách. Gõ không dấu vẫn khớp chữ có dấu.
 *
 * @param query Chữ đang tìm; rỗng thì giữ cả danh sách.
 * @param bookTitles Tên sách theo mã sách.
 * @return Các quy tắc khớp, giữ nguyên thứ tự.
 */
internal fun List<ContentFilterRule>.matching(query: String, bookTitles: Map<String, String>): List<ContentFilterRule> {
    if (query.isBlank()) return this
    // Một chữ cái thì quá ngắn cho BookTextQuery, tìm thẳng.
    val wanted = BookTextQuery.of(query)
    return filter { rule ->
        listOfNotNull(rule.pattern, rule.replacement, rule.bookId?.let(bookTitles::get)).any { text ->
            wanted?.findIn(BookTextQuery.normalize(text), limit = 1)?.isNotEmpty()
                ?: text.contains(query.trim(), ignoreCase = true)
        }
    }
}

/**
 * Nút ba chấm mở việc xuất và nhập từ điển phát âm.
 *
 * @param canExport `false` khi chưa có cách phát âm nào để xuất.
 * @param onExport Chọn chỗ lưu file.
 * @param onImport Chọn file để nhập.
 */
@Composable
private fun PronunciationFileMenu(canExport: Boolean, onExport: () -> Unit, onImport: () -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { isOpen = true }) {
            Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.content_filter_more))
        }
        DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.pronunciation_export)) },
                enabled = canExport,
                onClick = {
                    isOpen = false
                    onExport()
                }
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.pronunciation_import)) },
                onClick = {
                    isOpen = false
                    onImport()
                }
            )
        }
    }
}

/**
 * Ô tìm trong danh sách quy tắc.
 *
 * @param query Chữ đang tìm.
 * @param onQueryChange Gọi khi chữ đổi.
 */
@Composable
private fun RuleSearchField(query: String, onQueryChange: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = { Text(stringResource(R.string.content_filter_search_hint)) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        trailingIcon = if (query.isEmpty()) {
            null
        } else {
            {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.content_filter_search_clear))
                }
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    )
}

/**
 * Một công tắc lớn ở đầu màn; cả dòng bấm được.
 *
 * @param icon Biểu tượng của phần này.
 * @param title Tên phần.
 * @param description Phần này đổi cái gì.
 * @param checked Đang bật.
 * @param onCheckedChange Gọi khi người dùng đổi.
 */
@Composable
private fun MasterSwitchRow(
    icon: ImageVector,
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(28.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(text = description, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/**
 * Nhãn cho biết quy tắc chỉ dùng cho sách nào.
 *
 * @param bookId Mã sách của quy tắc.
 * @param title Tên sách, hoặc `null` khi sách không có trên kệ.
 * @return Chữ của nhãn.
 */
@Composable
private fun bookScopeLabel(bookId: String, title: String?): String = when {
    title != null -> stringResource(R.string.content_filter_book_badge, title)
    OnlineBookId.novelIdOrNull(bookId) != null -> stringResource(R.string.content_filter_online_book_badge)
    else -> stringResource(R.string.content_filter_unknown_book_badge)
}

/**
 * Lời nhắc trong ô "Thay thế bằng" khi còn trống.
 *
 * @param isSpeechOnly `true` khi quy tắc chỉ đổi cách phát âm.
 */
@Composable
private fun ReplacementPlaceholder(isSpeechOnly: Boolean) {
    Text(
        text = stringResource(
            if (isSpeechOnly) R.string.replace_text_speech_placeholder else R.string.replace_text_placeholder
        ),
        fontSize = 14.sp
    )
}

/**
 * Dòng chọn quy tắc chỉ đổi cách giọng đọc phát âm.
 *
 * @param checked Trạng thái hiện tại.
 * @param onCheckedChange Gọi khi người dùng đổi.
 */
@Composable
private fun SpeechOnlySwitchRow(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    OptionSwitchRow(
        label = stringResource(R.string.replace_text_speech_only_label),
        description = stringResource(R.string.replace_text_speech_only_desc),
        checked = checked,
        onCheckedChange = onCheckedChange
    )
}

/**
 * Hai công tắc về cách so mẫu: phân biệt hoa thường và trùng cả đoạn.
 *
 * @param isCaseSensitive Trạng thái phân biệt hoa thường.
 * @param onCaseSensitiveChange Gọi khi người dùng đổi.
 * @param isWholeParagraph Trạng thái chỉ khớp cả đoạn.
 * @param onWholeParagraphChange Gọi khi người dùng đổi.
 */
@Composable
private fun MatchOptionRows(
    isCaseSensitive: Boolean,
    onCaseSensitiveChange: (Boolean) -> Unit,
    isWholeParagraph: Boolean,
    onWholeParagraphChange: (Boolean) -> Unit
) {
    OptionSwitchRow(
        label = stringResource(R.string.content_filter_case_label),
        description = stringResource(R.string.content_filter_case_desc),
        checked = isCaseSensitive,
        onCheckedChange = onCaseSensitiveChange
    )
    OptionSwitchRow(
        label = stringResource(R.string.content_filter_whole_label),
        description = stringResource(R.string.content_filter_whole_desc),
        checked = isWholeParagraph,
        onCheckedChange = onWholeParagraphChange
    )
}

/**
 * Một công tắc có giải thích ngắn; cả dòng bấm được.
 *
 * @param label Tên tùy chọn.
 * @param description Giải thích.
 * @param checked Trạng thái hiện tại.
 * @param onCheckedChange Gọi khi người dùng đổi.
 */
@Composable
private fun OptionSwitchRow(label: String, description: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/**
 * Hàng hiển thị một quy tắc lọc/thay thế trong danh sách.
 *
 * @param rule Quy tắc lọc/thay thế.
 * @param bookTitle Tên sách khi quy tắc chỉ dùng cho một sách.
 * @param onToggle Callback bật/tắt quy tắc.
 * @param onDelete Callback xóa quy tắc.
 * @param onEdit Callback mở chỉnh sửa quy tắc.
 */
@Composable
private fun RuleItemRow(
    rule: ContentFilterRule,
    bookTitle: String?,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
    onEdit: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEdit),
        colors = CardDefaults.cardColors(
            containerColor = if (rule.isEnabled) {
                MaterialTheme.colorScheme.surface
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            }
        ),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (rule.replacement.isNotBlank()) {
                        Text(
                            text = stringResource(R.string.content_filter_rule_format, rule.pattern, rule.replacement),
                            fontWeight = FontWeight.Medium,
                            fontSize = 15.sp,
                            color = if (rule.isEnabled) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    } else {
                        Text(
                            text = rule.pattern,
                            fontWeight = FontWeight.Medium,
                            fontSize = 15.sp,
                            color = if (rule.isEnabled) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
                        ) {
                            Text(
                                text = stringResource(R.string.content_filter_rule_delete_tag),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                if (rule.isSpeechOnly) {
                    Text(
                        text = stringResource(R.string.content_filter_speech_only_badge),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }

                rule.bookId?.let { bookId ->
                    Text(
                        text = bookScopeLabel(bookId, bookTitle),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }

                if (rule.isCaseSensitive) {
                    Text(
                        text = stringResource(R.string.content_filter_case_badge),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }

                if (rule.isWholeParagraph) {
                    Text(
                        text = stringResource(R.string.content_filter_whole_badge),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }

                if (rule.isRegex) {
                    Text(
                        text = stringResource(R.string.content_filter_regex_badge),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onEdit) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = stringResource(R.string.content_filter_action_edit),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Switch(
                    checked = rule.isEnabled,
                    onCheckedChange = { onToggle() },
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = stringResource(R.string.content_filter_action_delete),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

/**
 * BottomSheet chỉnh sửa một quy tắc lọc/thay thế nội dung.
 *
 * @param rule Quy tắc cần chỉnh sửa.
 * @param bookTitle Tên sách khi quy tắc chỉ dùng cho một sách.
 * @param findOther Tìm quy tắc khác khớp đúng cùng những chữ với quy tắc đang sửa.
 * @param onDismiss Callback khi đóng BottomSheet.
 * @param onSaveRule Callback nhận quy tắc sau khi chỉnh sửa.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditFilterRuleBottomSheet(
    rule: ContentFilterRule,
    bookTitle: String?,
    findOther: (ContentFilterRule) -> ContentFilterRule?,
    onDismiss: () -> Unit,
    onSaveRule: (ContentFilterRule) -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        EditFilterRuleContent(rule = rule, bookTitle = bookTitle, findOther = findOther, onSaveRule = onSaveRule)
    }
}

/**
 * Nội dung cuộn được của bảng sửa quy tắc.
 *
 * @param rule Quy tắc cần chỉnh sửa.
 * @param bookTitle Tên sách khi quy tắc chỉ dùng cho một sách.
 * @param findOther Tìm quy tắc khác khớp đúng cùng những chữ với quy tắc đang sửa.
 * @param onSaveRule Callback nhận quy tắc sau khi chỉnh sửa.
 */
@Composable
private fun EditFilterRuleContent(
    rule: ContentFilterRule,
    bookTitle: String?,
    findOther: (ContentFilterRule) -> ContentFilterRule?,
    onSaveRule: (ContentFilterRule) -> Unit
) {
    var pattern by remember(rule.pattern) { mutableStateOf(rule.pattern) }
    var replacement by remember(rule.replacement) { mutableStateOf(rule.replacement) }
    var isRegex by remember(rule.isRegex) { mutableStateOf(rule.isRegex) }
    var isSpeechOnly by remember(rule.isSpeechOnly) { mutableStateOf(rule.isSpeechOnly) }
    var isCaseSensitive by remember(rule.isCaseSensitive) { mutableStateOf(rule.isCaseSensitive) }
    var isWholeParagraph by remember(rule.isWholeParagraph) { mutableStateOf(rule.isWholeParagraph) }
    var isBookOnly by remember(rule.bookId) { mutableStateOf(rule.bookId != null) }

    val invalidRegexMessage = stringResource(R.string.content_filter_invalid_regex)
    val errorMessage = remember(pattern, isRegex) {
        if (pattern.isBlank()) null
        else if (isRegex && !isJavaScriptCompatibleRegex(pattern)) {
            invalidRegexMessage
        } else null
    }

    val isInputValid = pattern.isNotBlank() && errorMessage == null
    val edited = rule.copy(
        pattern = pattern.trim(),
        replacement = replacement,
        isRegex = isRegex,
        isSpeechOnly = isSpeechOnly,
        isCaseSensitive = isCaseSensitive,
        isWholeParagraph = isWholeParagraph,
        bookId = rule.bookId.takeIf { isBookOnly && isSpeechOnly }
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 8.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = stringResource(R.string.replace_text_edit_title),
            style = MaterialTheme.typography.titleLarge.copy(
                fontWeight = FontWeight.Bold
            ),
            modifier = Modifier.fillMaxWidth()
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.replace_text_original_label),
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium)
            )
            OutlinedTextField(
                value = pattern,
                onValueChange = { pattern = it },
                isError = errorMessage != null,
                supportingText = errorMessage?.let { error ->
                    { Text(text = error, color = MaterialTheme.colorScheme.error) }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.replace_text_replacement_label),
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium)
            )
            OutlinedTextField(
                value = replacement,
                onValueChange = { replacement = it },
                placeholder = { ReplacementPlaceholder(isSpeechOnly) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )
        }

        SpeechOnlySwitchRow(checked = isSpeechOnly, onCheckedChange = { isSpeechOnly = it })

        val bookId = rule.bookId
        if (bookId != null && isSpeechOnly) {
            OptionSwitchRow(
                label = bookScopeLabel(bookId, bookTitle),
                description = stringResource(R.string.replace_text_book_only_desc),
                checked = isBookOnly,
                onCheckedChange = { isBookOnly = it }
            )
        }

        MatchOptionRows(
            isCaseSensitive = isCaseSensitive,
            onCaseSensitiveChange = { isCaseSensitive = it },
            isWholeParagraph = isWholeParagraph,
            onWholeParagraphChange = { isWholeParagraph = it }
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.replace_text_regex_label),
                style = MaterialTheme.typography.bodyMedium
            )
            Switch(
                checked = isRegex,
                onCheckedChange = { isRegex = it }
            )
        }

        if (isInputValid) {
            findOther(edited)?.let { other ->
                Text(
                    text = if (other.replacement.isBlank()) {
                        stringResource(R.string.content_filter_duplicate_other_empty)
                    } else {
                        stringResource(R.string.content_filter_duplicate_other, other.pattern, other.replacement)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        Button(
            onClick = {
                if (isInputValid) {
                    onSaveRule(edited)
                }
            },
            enabled = isInputValid,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
        ) {
            Text(
                text = stringResource(R.string.replace_text_save_button),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
            )
        }
    }
}

/** Xem trước phần sửa một quy tắc phát âm riêng của sách. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun EditFilterRulePreview() {
    EpubProTheme(darkTheme = isSystemInDarkTheme()) {
        Surface {
            EditFilterRuleContent(
                rule = ContentFilterRule(
                    pattern = "Klein",
                    replacement = "Clai",
                    isSpeechOnly = true,
                    bookId = "book"
                ),
                bookTitle = "Quỷ Bí Chi Chủ: Hành trình của kẻ khờ",
                findOther = { ContentFilterRule(pattern = "Klein", replacement = "Kờ lên") },
                onSaveRule = {}
            )
        }
    }
}

/** Xem trước ô tìm và một quy tắc riêng của truyện online. */
@Preview(name = "Danh sách sáng", widthDp = 360)
@Preview(name = "Danh sách tối", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Danh sách chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun FilterRuleListPreview() {
    val rule = ContentFilterRule(pattern = "Klein", replacement = "Clai", isSpeechOnly = true, bookId = OnlineBookId.of("1"))
    EpubProTheme(darkTheme = isSystemInDarkTheme()) {
        Surface {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                DuplicateRuleNotice(rule)
                RuleSearchField(query = "klein", onQueryChange = {})
                RuleItemRow(rule = rule, bookTitle = null, onToggle = {}, onDelete = {}, onEdit = {})
            }
        }
    }
}
