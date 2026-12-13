package com.epubpro.feature.library.online

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import coil.compose.AsyncImage
import com.epubpro.core.designsystem.R
import com.epubpro.core.storage.SavedWebChapter
import com.epubpro.core.storage.WebSearchSite
import com.epubpro.core.webnovel.WebNovelSearchResult
import com.epubpro.feature.library.components.GeneratedBookCover

/**
 * Tìm truyện trên các trang web; bấm vào truyện để đọc bằng Reader.
 *
 * @param snackbarHostState Nơi hiện thông báo.
 * @param onOpenBook Callback mở sách trong Reader.
 * @param onOpenBrowser Callback mở trang trong trình duyệt tích hợp.
 * @param viewModel ViewModel tìm kiếm.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WebNovelSearchContent(
    snackbarHostState: SnackbarHostState,
    onOpenBook: (SavedWebChapter) -> Unit,
    onOpenBrowser: (String) -> Unit,
    viewModel: WebNovelSearchViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnOpenBook by rememberUpdatedState(onOpenBook)
    val currentOnOpenBrowser by rememberUpdatedState(onOpenBrowser)

    LaunchedEffect(viewModel, lifecycleOwner, snackbarHostState) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.events.collect { event ->
                when (event) {
                    is WebNovelSearchEvent.OpenBook -> currentOnOpenBook(event.chapter)
                    is WebNovelSearchEvent.OpenBrowser -> currentOnOpenBrowser(event.url)
                    is WebNovelSearchEvent.Message -> snackbarHostState.showSnackbar(context.getString(event.textRes))
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = uiState.query,
                onValueChange = viewModel::onQueryChanged,
                placeholder = {
                    Text(
                        stringResource(R.string.web_search_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (uiState.query.isNotEmpty()) {
                        IconButton(onClick = { viewModel.onQueryChanged("") }) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.online_search_clear))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    focusManager.clearFocus()
                    viewModel.search()
                }),
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 6.dp)
            )
            IconButton(onClick = { viewModel.setSitesVisible(true) }) {
                Icon(Icons.Default.Language, contentDescription = stringResource(R.string.web_search_sites_title))
            }
        }
        val googleQuery = stringResource(R.string.web_search_google_query, uiState.query.trim())
        val ebookQuery = stringResource(R.string.ebook_search_query_suffix, uiState.query.trim())
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            TextButton(
                onClick = {
                    focusManager.clearFocus()
                    viewModel.searchEbooks(ebookQuery)
                },
                enabled = uiState.query.isNotBlank()
            ) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.ebook_search), modifier = Modifier.padding(start = 8.dp))
            }
            TextButton(
                onClick = {
                    focusManager.clearFocus()
                    viewModel.searchGoogle(googleQuery)
                },
                enabled = uiState.query.isNotBlank()
            ) {
                Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.web_search_google), modifier = Modifier.padding(start = 8.dp))
            }
        }
        when {
            uiState.searchedQuery.isEmpty() -> CenteredText(stringResource(R.string.web_search_intro))
            uiState.sections.isEmpty() -> CenteredText(stringResource(R.string.web_search_no_sites))
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                uiState.sections.forEach { section ->
                    searchSection(
                        section = section,
                        onOpen = viewModel::open,
                        onRetry = { viewModel.retry(section.site) },
                        onOpenBrowser = { viewModel.openSiteInBrowser(section.site) }
                    )
                }
            }
        }
    }

    uiState.opening?.let { opening ->
        AlertDialog(
            onDismissRequest = viewModel::continueInBackground,
            title = { Text(opening.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        if (opening.downloaded == 0) stringResource(R.string.web_search_opening)
                        else stringResource(R.string.web_search_opening_progress, opening.downloaded)
                    )
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::continueInBackground) { Text(stringResource(R.string.action_background)) }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelOpening) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }
    if (uiState.showSites) {
        val ebookHosts by viewModel.ebookHosts.collectAsStateWithLifecycle()
        SearchSitesDialog(
            uiState = uiState,
            ebookHosts = ebookHosts,
            onRemoveEbookSite = viewModel::removeEbookSite,
            onAddEbookSite = viewModel::addEbookSite,
            onDismiss = { viewModel.setSitesVisible(false) },
            onEnabledChange = viewModel::setSiteEnabled,
            onRemove = viewModel::removeSite,
            onRename = viewModel::renameSite,
            onAdd = viewModel::addSite
        )
    }
}

/**
 * Các mục của một trang: tên trang, rồi kết quả, thông báo trống hoặc lỗi.
 *
 * @receiver Phạm vi danh sách.
 * @param section Kết quả của trang.
 * @param onOpen Callback mở truyện.
 * @param onRetry Callback tìm lại.
 * @param onOpenBrowser Callback mở trang trong trình duyệt.
 */
private fun LazyListScope.searchSection(
    section: WebSearchSection,
    onOpen: (WebNovelSearchResult) -> Unit,
    onRetry: () -> Unit,
    onOpenBrowser: () -> Unit
) {
    val host = section.site.host
    item(key = "header_$host", contentType = "header") {
        Text(
            text = host,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp, bottom = 4.dp)
                .semantics { heading() }
        )
    }
    when (val state = section.state) {
        WebSearchSectionState.Loading -> item(key = "status_$host", contentType = "status") {
            CircularProgressIndicator(modifier = Modifier.padding(8.dp).size(24.dp), strokeWidth = 2.dp)
        }
        is WebSearchSectionState.Failed -> item(key = "status_$host", contentType = "status") {
            Column {
                Text(stringResource(state.messageRes), style = MaterialTheme.typography.bodyMedium)
                Row {
                    TextButton(onClick = onRetry) { Text(stringResource(R.string.online_library_retry)) }
                    TextButton(onClick = onOpenBrowser) { Text(stringResource(R.string.reader_web_open_source)) }
                }
            }
        }
        is WebSearchSectionState.Loaded -> if (state.results.isEmpty()) {
            item(key = "status_$host", contentType = "status") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.web_search_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onOpenBrowser) { Text(stringResource(R.string.reader_web_open_source)) }
                }
            }
        } else {
            items(state.results, key = { "$host ${it.url}" }, contentType = { "result" }) { result ->
                SearchResultRow(result = result, onClick = { onOpen(result) })
            }
        }
    }
}

/**
 * Một truyện trong kết quả.
 *
 * @param result Truyện.
 * @param onClick Callback khi bấm.
 */
@Composable
private fun SearchResultRow(result: WebNovelSearchResult, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(width = 44.dp, height = 60.dp)
                .clip(RoundedCornerShape(6.dp))
        ) {
            GeneratedBookCover(title = result.title, author = result.author.orEmpty(), modifier = Modifier.fillMaxSize())
            result.coverUrl?.let { cover ->
                AsyncImage(
                    model = cover,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
        Column(modifier = Modifier.padding(start = 12.dp)) {
            Text(
                result.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            result.author?.let { author ->
                Text(
                    author,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Hộp thoại chọn trang dùng để tìm và thêm trang mới.
 *
 * @param uiState Trạng thái tìm kiếm.
 * @param onDismiss Callback đóng.
 * @param onEnabledChange Callback bật/tắt trang.
 * @param onRemove Callback xóa trang.
 * @param onRename Callback đổi tên miền của trang (trang, địa chỉ mới).
 * @param onAdd Callback thêm trang theo địa chỉ.
 * @param ebookHosts Tên miền các trang ebook.
 * @param onRemoveEbookSite Callback xóa trang ebook.
 * @param onAddEbookSite Callback thêm trang ebook theo địa chỉ.
 */
@Composable
private fun SearchSitesDialog(
    uiState: WebNovelSearchUiState,
    onDismiss: () -> Unit,
    onEnabledChange: (WebSearchSite, Boolean) -> Unit,
    onRemove: (WebSearchSite) -> Unit,
    onRename: (WebSearchSite, String) -> Unit,
    onAdd: (String) -> Unit,
    ebookHosts: List<String>,
    onRemoveEbookSite: (String) -> Unit,
    onAddEbookSite: (String) -> Unit
) {
    var address by rememberSaveable { mutableStateOf("") }
    var renamingHost by rememberSaveable { mutableStateOf<String?>(null) }
    uiState.sites.firstOrNull { it.host == renamingHost }?.let { site ->
        RenameSiteDialog(
            host = site.host,
            onConfirm = { newAddress ->
                renamingHost = null
                onRename(site, newAddress)
            },
            onDismiss = { renamingHost = null }
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.web_search_sites_title)) },
        text = {
            Column {
                // Đo ô địa chỉ trước để bàn phím chỉ thu hẹp phần danh sách có thể cuộn.
                LazyColumn(modifier = Modifier.weight(1f, fill = false).heightIn(max = 280.dp)) {
                    items(uiState.sites, key = { it.host }) { site ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                site.host,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Switch(checked = site.enabled, onCheckedChange = { onEnabledChange(site, it) })
                            IconButton(onClick = { renamingHost = site.host }) {
                                Icon(
                                    Icons.Default.Edit,
                                    contentDescription = stringResource(R.string.web_search_site_rename, site.host)
                                )
                            }
                            IconButton(onClick = { onRemove(site) }) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = stringResource(R.string.web_search_site_remove, site.host)
                                )
                            }
                        }
                    }
                    item(key = "ebook_header", contentType = "header") {
                        Text(
                            stringResource(R.string.ebook_sites_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .padding(top = 12.dp)
                                .semantics { heading() }
                        )
                    }
                    items(ebookHosts, key = { "ebook $it" }, contentType = { "ebook" }) { host ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(host, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            IconButton(onClick = { onRemoveEbookSite(host) }) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = stringResource(R.string.web_search_site_remove, host)
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text(stringResource(R.string.web_search_site_address)) },
                    singleLine = true,
                    enabled = !uiState.addingSite,
                    isError = uiState.addSiteErrorRes != null,
                    supportingText = uiState.addSiteErrorRes?.let { errorRes -> { Text(stringResource(errorRes)) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onAdd(address) }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(address) }, enabled = address.isNotBlank() && !uiState.addingSite) {
                Text(stringResource(if (uiState.addingSite) R.string.web_search_site_checking else R.string.web_search_site_add))
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.web_search_sites_close)) }
                TextButton(onClick = { onAddEbookSite(address) }, enabled = address.isNotBlank()) {
                    Text(stringResource(R.string.ebook_site_add))
                }
            }
        }
    )
}

/**
 * Hộp thoại nhập địa chỉ mới cho trang truyện đã đổi tên miền.
 *
 * @param host Tên miền đang dùng.
 * @param onConfirm Callback nhận địa chỉ mới.
 * @param onDismiss Callback đóng hộp thoại.
 */
@Composable
private fun RenameSiteDialog(host: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var address by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.web_search_site_rename_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.web_search_site_rename_message, host))
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text(stringResource(R.string.web_search_site_rename_address)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (address.isNotBlank()) onConfirm(address) }),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(address) }, enabled = address.isNotBlank()) {
                Text(stringResource(R.string.web_search_site_rename_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}

/**
 * Chữ hướng dẫn ở giữa màn hình.
 *
 * @param text Nội dung.
 */
@Composable
private fun CenteredText(text: String) {
    Box(modifier = Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
        Text(
            text,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
