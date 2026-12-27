package com.epubpro.app.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.epubpro.core.storage.OnlineComicProgressStore
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.navArgument
import androidx.compose.ui.res.stringResource
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.theme.EpubProTheme
import com.epubpro.core.designsystem.theme.LocalEpubProAccentColors
import com.epubpro.core.reader.tts.ListeningBook
import com.epubpro.core.reader.tts.TtsOpenBookContract
import com.epubpro.core.reader.tts.TtsOpenBookRequest
import com.epubpro.core.reader.tts.rememberListeningPanelState
import com.epubpro.domain.model.BookSourceFormat
import com.epubpro.domain.model.NowListening
import com.epubpro.domain.model.OnlineBookId
import com.epubpro.feature.bookmark.BookmarkScreen
import com.epubpro.feature.bookmark.BookmarkViewModel
import com.epubpro.feature.browser.BrowserScreen
import com.epubpro.feature.browser.BrowserViewModel
import com.epubpro.feature.comic.ComicReaderScreen
import com.epubpro.feature.comic.ComicReaderViewModel
import com.epubpro.feature.comic.OnlineComicReaderScreen
import com.epubpro.feature.comic.OnlineComicReaderViewModel
import com.epubpro.feature.library.LibraryScreen
import com.epubpro.feature.profile.ProfileScreen
import com.epubpro.feature.profile.ReadingDefaultsScreen
import com.epubpro.feature.profile.PageTurnControlScreen
import com.epubpro.feature.profile.auth.LoginScreen
import com.epubpro.feature.reader.ReaderScreen
import com.epubpro.feature.reader.ReaderTextJump
import com.epubpro.feature.reader.ReaderViewModel
import com.epubpro.feature.reader.tts.BookListeningHost
import com.epubpro.feature.reader.tts.TtsMiniPlayerBar
import com.epubpro.feature.search.SearchScreen
import com.epubpro.feature.search.SearchViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.emptyFlow

/** Từ khóa tìm trong sách gần nhất, lưu cùng Reader đang mở. */
private const val LAST_SEARCH_QUERY_KEY = "last_search_query"

@Composable
fun AppNavHost(
    navController: NavHostController,
    openBookRequests: Flow<TtsOpenBookRequest> = emptyFlow(),
    openLibraryRequests: Flow<Unit> = emptyFlow(),
    openComicRequests: Flow<String> = emptyFlow(),
    openBrowserRequests: Flow<String> = emptyFlow(),
    sessionExpiredEvents: Flow<Unit> = emptyFlow()
) {
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination

    LaunchedEffect(navController, openBookRequests) {
        openBookRequests.collect { request ->
            val currentRoute = navController.currentDestination?.route
            if (currentRoute == Screen.Reader.route || currentRoute == Screen.OnlineChapterReader.route) {
                navController.popBackStack()
            }
            navController.navigate(
                readerRouteFor(
                    bookId = request.bookId,
                    chapterIndex = request.chapterIndex,
                    openTtsPlayer = request.openTtsPlayer
                )
            ) {
                launchSingleTop = true
            }
        }
    }

    val appContext = LocalContext.current.applicationContext
    LaunchedEffect(navController, openComicRequests) {
        openComicRequests.collect { bookId ->
            // Sách gần nhất có thể là truyện online (ID ONLINE_COMIC_, filePath là URL): phải mở Reader online.
            val route = comicRouteFor(appContext, bookId) ?: return@collect
            val currentRoute = navController.currentDestination?.route
            if (currentRoute == Screen.ComicReader.route || currentRoute == Screen.OnlineComicReader.route) {
                navController.popBackStack()
            }
            navController.navigate(route) {
                launchSingleTop = true
            }
        }
    }

    LaunchedEffect(navController, openBrowserRequests) {
        openBrowserRequests.collect { url ->
            // Mỗi lần chia sẻ link thay màn trình duyệt cũ thay vì chồng thêm; popUpTo bỏ qua nếu chưa có.
            navController.navigate(Screen.Browser.createRoute(url)) {
                popUpTo(Screen.Browser.route) { inclusive = true }
            }
        }
    }

    LaunchedEffect(navController, openLibraryRequests) {
        openLibraryRequests.collect {
            navController.navigate(Screen.Bookshelf.route) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = false
                }
                launchSingleTop = true
            }
        }
    }

    LaunchedEffect(navController, sessionExpiredEvents) {
        sessionExpiredEvents.collect {
            Toast.makeText(
                appContext,
                appContext.getString(R.string.online_download_error_session_expired),
                Toast.LENGTH_LONG
            ).show()
            if (navController.currentDestination?.route != Screen.Login.route) {
                navController.navigate(Screen.Login.route) {
                    launchSingleTop = true
                }
            }
        }
    }

    val topLevelDestinations = TopLevelDestination.values().toList()
    val isTopLevelDestination = topLevelDestinations.any { it.route == currentDestination?.route }

    val nowListeningViewModel: NowListeningViewModel = hiltViewModel()
    // Chỉ thanh đang nghe đọc giá trị này: nó đổi theo từng câu, đọc ở đây thì cả khung app vẽ lại theo.
    val nowListening = nowListeningViewModel.nowListening.collectAsState()

    Scaffold(
        bottomBar = {
            if (isTopLevelDestination) Column(
                modifier = Modifier.background(MaterialTheme.colorScheme.background)
            ) {
                NowListeningBar(
                    nowListening = nowListening,
                    viewModel = nowListeningViewModel,
                    onExpand = { listening ->
                        navController.navigate(
                            readerRouteFor(
                                bookId = listening.bookId,
                                chapterIndex = listening.chapterIndex,
                                openTtsPlayer = true
                            )
                        ) { launchSingleTop = true }
                    }
                )
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    tonalElevation = 4.dp
                ) {
                    topLevelDestinations.forEach { destination ->
                        val selected =
                            currentDestination?.hierarchy?.any { it.route == destination.route } == true
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(destination.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = if (selected) destination.selectedIcon else destination.unselectedIcon,
                                    contentDescription = stringResource(destination.iconTextId)
                                )
                            },
                            label = {
                                Text(
                                    text = stringResource(destination.titleTextId),
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = 12.sp,
                                    letterSpacing = 0.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Screen.Bookshelf.route,
            // Báo phần inset đã chừa để Scaffold/TopAppBar của từng màn không cộng thanh trạng thái lần nữa.
            modifier = Modifier
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
        ) {
            composable(Screen.Browse.route) {
                com.epubpro.feature.library.online.OnlineLibraryScreen(
                    onNovelClick = { novelId ->
                        navController.navigate(Screen.OnlineNovelDetail.createRoute(novelId))
                    },
                    onNavigateToServerSettings = { navController.navigate(Screen.Profile.route) },
                    onOpenWebNovel = { saved ->
                        val chapterIndex = saved.chapterIndex
                        navController.navigate(
                            if (chapterIndex == null) Screen.Reader.createRoute(saved.bookId)
                            else Screen.Reader.createRoute(saved.bookId, chapterIndex)
                        )
                    },
                    onOpenBrowser = { url -> navController.navigate(Screen.Browser.createRoute(url)) }
                )
            }

            composable(
                route = Screen.OnlineNovelDetail.route,
                arguments = listOf(navArgument("novelId") { type = NavType.StringType })
            ) {
                com.epubpro.feature.library.online.OnlineNovelDetailScreen(
                    onNavigateBack = { navController.popBackStack() },
                    onReadChapter = { novelId, chapterIndex ->
                        navController.navigate(Screen.OnlineChapterReader.createRoute(novelId, chapterIndex))
                    },
                    onOpenDownloadedBook = { bookId -> navController.navigate(Screen.Reader.createRoute(bookId)) }
                )
            }

            composable(
                route = Screen.OnlineChapterReader.route,
                arguments = listOf(
                    navArgument("novelId") { type = NavType.StringType },
                    navArgument("chapterIndex") { type = NavType.StringType },
                    navArgument(TtsOpenBookContract.NAV_ARGUMENT_OPEN_TTS_PLAYER) {
                        type = NavType.BoolType
                        defaultValue = false
                    }
                )
            ) { backStackEntry ->
                val novelId = backStackEntry.arguments?.getString("novelId").orEmpty()
                val chapterNumber = (backStackEntry.arguments?.getString("chapterIndex")?.toIntOrNull() ?: 1)
                    .coerceAtLeast(1)
                val openTtsPlayer = backStackEntry.arguments
                    ?.getBoolean(TtsOpenBookContract.NAV_ARGUMENT_OPEN_TTS_PLAYER, false)
                    ?: false
                val initialBook = remember(novelId) {
                    ListeningBook(
                        id = OnlineBookId.of(novelId),
                        title = "",
                        author = "",
                        coverPath = null,
                        chapterTitles = emptyList()
                    )
                }
                val listeningPanel = rememberListeningPanelState(
                    book = initialBook,
                    isPlayerOpenInitially = openTtsPlayer
                )
                BookListeningHost(
                    state = listeningPanel,
                    currentChapterIndex = chapterNumber - 1,
                    onOpenChapter = { targetChapterIndex ->
                        navController.navigate(
                            Screen.OnlineChapterReader.createRoute(
                                novelId = novelId,
                                chapterIndex = targetChapterIndex + 1,
                                openTtsPlayer = listeningPanel.isPlayerOpen
                            )
                        ) {
                            popUpTo(Screen.OnlineChapterReader.route) { inclusive = true }
                        }
                    }
                ) { miniPlayerBar ->
                    com.epubpro.feature.library.online.OnlineChapterReaderScreen(
                        onNavigateBack = { navController.popBackStack() },
                        onOpenChapter = { targetNovelId, targetChapterNumber, keepPlayerOpen ->
                            navController.navigate(
                                Screen.OnlineChapterReader.createRoute(
                                    novelId = targetNovelId,
                                    chapterIndex = targetChapterNumber,
                                    openTtsPlayer = keepPlayerOpen
                                )
                            ) {
                                // Thay chương cũ để nút Trở về luôn ra màn chi tiết, không lùi từng chương.
                                popUpTo(Screen.OnlineChapterReader.route) { inclusive = true }
                            }
                        },
                        onOpenBookBible = { targetNovelId, targetChapterNumber ->
                            navController.navigate(Screen.BookBible.createRoute("ONLINE_NOVEL", targetNovelId, targetChapterNumber))
                        },
                        listeningPanel = listeningPanel,
                        listeningMiniBar = miniPlayerBar
                    )
                }
            }

            composable(Screen.Bookshelf.route) {
                val context = LocalContext.current
                LibraryScreen(
                    onBookClick = { bookId, sourceFormat ->
                        val route = if (
                            bookId.startsWith(OnlineComicProgressStore.COMIC_BOOK_ID_PREFIX) ||
                            sourceFormat == BookSourceFormat.CBZ
                        ) {
                            comicRouteFor(context.applicationContext, bookId)
                        } else {
                            Screen.Reader.createRoute(bookId)
                        }
                        if (route != null) {
                            navController.navigate(route)
                        }
                    },
                    onListenClick = { bookId ->
                        navController.navigate(
                            Screen.Reader.createRoute(
                                bookId = bookId,
                                // Đang nghe dở chính sách này thì mở đúng chương đang nghe.
                                chapterIndex = nowListening.value?.takeIf { it.bookId == bookId }?.chapterIndex,
                                startListening = true
                            )
                        )
                    },
                    onNavigateToBookmarks = {
                        navController.navigate(Screen.Bookmark.createRoute(BookmarkViewModel.ALL_BOOKS_ID))
                    },
                    onNavigateToOnlineLibrary = {
                        navController.navigate(Screen.Browse.route) {
                            launchSingleTop = true
                        }
                    },
                    onNavigateToBrowser = { navController.navigate(Screen.Browser.createRoute(null)) }
                )
            }

            composable(Screen.StoryProgress.route) {
                com.epubpro.feature.bookbible.StoryProgressScreen(
                    onOpenReview = { bookId ->
                        navController.navigate(Screen.StoryReview.createRoute(bookId))
                    },
                    onOpenBookBible = { source, chapterNumber ->
                        navController.navigate(
                            Screen.BookBible.createRoute(
                                sourceType = source.type.name,
                                sourceId = source.sourceId,
                                chapterNumber = chapterNumber
                            )
                        )
                    }
                )
            }

            composable(
                route = Screen.StoryReview.route,
                arguments = listOf(navArgument("bookId") { type = NavType.StringType })
            ) {
                com.epubpro.feature.bookbible.StoryReviewScreen(
                    onNavigateBack = { navController.popBackStack() }
                )
            }

            composable(Screen.Profile.route) {
                ProfileScreen(
                    onNavigateToLogin = { navController.navigate(Screen.Login.route) },
                    onNavigateToAudioSettings = { navController.navigate(Screen.AudioSettings.route) },
                    onNavigateToReadingDefaults = { navController.navigate(Screen.ReadingDefaults.route) },
                    onNavigateToPageTurnControl = { navController.navigate(Screen.PageTurnControl.route) },
                    onNavigateToContentFilter = { navController.navigate(Screen.ContentFilter.route) },
                    onNavigateToConvertDictionaries = { navController.navigate(Screen.ConvertDictionaries.route) },
                    onNavigateToStorage = { navController.navigate(Screen.Storage.route) },
                    onOpenOnlineNovel = { novelId ->
                        navController.navigate(Screen.OnlineNovelDetail.createRoute(novelId))
                    },
                    onOpenWebPage = { url -> navController.navigate(Screen.Browser.createRoute(url)) }
                )
            }

            composable(Screen.ConvertDictionaries.route) {
                com.epubpro.feature.profile.convert.ConvertDictionaryScreen(
                    onNavigateBack = { navController.popBackStack() }
                )
            }

            composable(Screen.Storage.route) {
                com.epubpro.feature.profile.storage.StorageScreen(
                    onNavigateBack = { navController.popBackStack() }
                )
            }

            composable(Screen.Login.route) {
                LoginScreen(
                    onNavigateBack = { navController.popBackStack() },
                    onLoginSuccess = { navController.popBackStack() }
                )
            }

            composable(Screen.ContentFilter.route) {
                com.epubpro.feature.profile.filter.ContentFilterSettingsScreen(
                    onNavigateBack = { navController.popBackStack() }
                )
            }

            composable(Screen.AudioSettings.route) {
                com.epubpro.feature.profile.audio.AudioSettingsScreen(
                    onNavigateBack = { navController.popBackStack() }
                )
            }

            composable(Screen.ReadingDefaults.route) {
                ReadingDefaultsScreen(
                    onNavigateBack = { navController.popBackStack() },
                    onNavigateToPageTurnControl = { navController.navigate(Screen.PageTurnControl.route) }
                )
            }

            composable(Screen.PageTurnControl.route) {
                PageTurnControlScreen(
                    onNavigateBack = { navController.popBackStack() }
                )
            }

            composable(
                route = Screen.Reader.route,
                arguments = listOf(
                    navArgument("bookId") { type = NavType.StringType },
                    navArgument(TtsOpenBookContract.NAV_ARGUMENT_CHAPTER_INDEX) {
                        type = NavType.IntType
                        defaultValue = TtsOpenBookContract.NO_CHAPTER_OVERRIDE
                    },
                    navArgument(TtsOpenBookContract.NAV_ARGUMENT_OPEN_TTS_PLAYER) {
                        type = NavType.BoolType
                        defaultValue = false
                    },
                    navArgument(ReaderViewModel.ARG_START_LISTENING) {
                        type = NavType.BoolType
                        defaultValue = false
                    },
                    navArgument(ReaderViewModel.ARG_LOCATOR) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    }
                )
            ) { readerEntry ->
                val textJump by readerEntry.savedStateHandle
                    .getStateFlow<Bundle?>(ReaderTextJump.RESULT_KEY, null)
                    .collectAsState()
                ReaderScreen(
                    onNavigateBack = { navController.popBackStack() },
                    onOpenSearch = { bookId, query ->
                        // Không kèm từ khóa mới thì mở lại từ khóa vừa tìm trong lần đọc này.
                        val lastQuery = readerEntry.savedStateHandle.get<String>(LAST_SEARCH_QUERY_KEY)
                        navController.navigate(Screen.Search.createRoute(bookId, query ?: lastQuery.orEmpty())) {
                            launchSingleTop = true
                        }
                    },
                    textJump = remember(textJump) { textJump?.let(ReaderTextJump::fromBundle) },
                    onTextJumpHandled = { readerEntry.savedStateHandle[ReaderTextJump.RESULT_KEY] = null },
                    onOpenWebChapter = { url, bookId -> navController.navigate(Screen.Browser.createRoute(url, bookId)) },
                    onOpenBookBible = { bookId, chapterNumber ->
                        navController.navigate(Screen.BookBible.createRoute("LOCAL_EPUB", bookId, chapterNumber))
                    }
                )
            }

            composable(
                route = Screen.Browser.route,
                arguments = listOf(
                    navArgument(BrowserViewModel.ARG_URL) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                    navArgument(BrowserViewModel.ARG_RETURN_BOOK_ID) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    }
                )
            ) {
                BrowserScreen(
                    onNavigateBack = { navController.popBackStack() },
                    onOpenSavedBook = { bookId, chapterIndex -> navController.navigate(Screen.Reader.createRoute(bookId, chapterIndex)) },
                    onOpenBook = { bookId -> navController.navigate(Screen.Reader.createRoute(bookId)) },
                    onOpenComicChapter = { chapterUrl -> navController.navigate(Screen.OnlineComicReader.createRoute(chapterUrl)) }
                )
            }

            composable(
                route = Screen.ComicReader.route,
                arguments = listOf(navArgument(ComicReaderViewModel.ARG_BOOK_ID) { type = NavType.StringType })
            ) {
                // Trình đọc truyện luôn nền đen nên ép scheme tối để màu nhấn đủ tương phản.
                EpubProTheme(darkTheme = true, accentColors = LocalEpubProAccentColors.current) {
                    ComicReaderScreen(onNavigateBack = { navController.popBackStack() })
                }
            }

            composable(
                route = Screen.OnlineComicReader.route,
                arguments = listOf(
                    navArgument(OnlineComicReaderViewModel.ARG_CHAPTER_URL) { type = NavType.StringType },
                    navArgument(OnlineComicReaderViewModel.ARG_RESUME_PROGRESS) {
                        type = NavType.BoolType
                        defaultValue = false
                    }
                )
            ) {
                // Trình đọc truyện luôn nền đen nên ép scheme tối để màu nhấn đủ tương phản.
                EpubProTheme(darkTheme = true, accentColors = LocalEpubProAccentColors.current) {
                    OnlineComicReaderScreen(
                        onNavigateBack = { navController.popBackStack() },
                        onOpenInBrowser = { url -> navController.navigate(Screen.Browser.createRoute(url)) }
                    )
                }
            }

            composable(
                route = Screen.BookBible.route,
                arguments = listOf(
                    navArgument("sourceType") { type = NavType.StringType },
                    navArgument("sourceId") { type = NavType.StringType },
                    navArgument("chapterNumber") { type = NavType.StringType }
                )
            ) {
                com.epubpro.feature.bookbible.BookBibleScreen(
                    onNavigateBack = { navController.popBackStack() }
                )
            }

            composable(
                route = Screen.Bookmark.route,
                arguments = listOf(navArgument("bookId") { type = NavType.StringType })
            ) { backStackEntry ->
                val routeBookId = backStackEntry.arguments?.getString("bookId").orEmpty()
                BookmarkScreen(
                    onNavigateBack = { navController.popBackStack() },
                    onJumpToCfi = { chapterIndex, cfi ->
                        if (routeBookId.isNotBlank() && routeBookId != BookmarkViewModel.ALL_BOOKS_ID) {
                            navController.navigate(
                                Screen.Reader.createRoute(routeBookId, chapterIndex, locator = cfi)
                            )
                        } else {
                            navController.popBackStack()
                        }
                    },
                    onJumpToBookChapter = { itemBookId, chapterIndex, cfi ->
                        val resolvedBookId = itemBookId
                            .takeIf { it.isNotBlank() && it != BookmarkViewModel.ALL_BOOKS_ID }
                            ?: routeBookId.takeIf { it.isNotBlank() && it != BookmarkViewModel.ALL_BOOKS_ID }
                        if (resolvedBookId != null) {
                            navController.navigate(
                                Screen.Reader.createRoute(resolvedBookId, chapterIndex, locator = cfi)
                            )
                        } else {
                            navController.popBackStack()
                        }
                    }
                )
            }

            composable(
                route = Screen.Search.route,
                arguments = listOf(
                    navArgument(SearchViewModel.ARG_BOOK_ID) { type = NavType.StringType },
                    navArgument(SearchViewModel.ARG_QUERY) {
                        type = NavType.StringType
                        defaultValue = ""
                    }
                )
            ) {
                SearchScreen(
                    onNavigateBack = { navController.popBackStack() },
                    onResultClick = { result, query ->
                        // Trả kết quả về Reader đang mở bên dưới thay vì chồng thêm một Reader mới.
                        navController.previousBackStackEntry?.savedStateHandle?.let { readerState ->
                            readerState[LAST_SEARCH_QUERY_KEY] = query
                            readerState[ReaderTextJump.RESULT_KEY] = ReaderTextJump(
                                chapterIndex = result.chapterIndex,
                                snippet = result.snippet,
                                matchStart = result.matchStart,
                                matchLength = result.matchLength
                            ).toBundle()
                        }
                        navController.popBackStack()
                    }
                )
            }
        }
    }
}

/**
 * Thanh đang nghe ở các tab chính. Tự đọc phiên nghe để mỗi câu mới chỉ vẽ lại thanh này, không vẽ lại thanh điều hướng.
 *
 * @param nowListening Phiên nghe đang mở, giá trị `null` thì không hiện gì.
 * @param viewModel Nơi điều khiển phiên nghe và cho biết tên sách.
 * @param onExpand Mở màn nghe đầy đủ của phiên được chọn.
 */
@Composable
private fun NowListeningBar(
    nowListening: State<NowListening?>,
    viewModel: NowListeningViewModel,
    onExpand: (NowListening) -> Unit
) {
    val listening = nowListening.value ?: return
    val bookTitle by viewModel.bookTitle.collectAsState()
    TtsMiniPlayerBar(
        playerState = listening.playerState,
        title = bookTitle,
        onExpand = { nowListening.value?.let(onExpand) },
        onPlayPause = viewModel::togglePlayback,
        onClose = viewModel::stop
    )
}

/**
 * Chọn route màn đọc ứng với ID phiên nghe: truyện online chưa tải về mở [Screen.OnlineChapterReader],
 * sách trong thư viện mở [Screen.Reader].
 *
 * @param bookId ID sách trong thư viện hoặc ID [OnlineBookId] của truyện online.
 * @param chapterIndex Chỉ số chương đếm từ 0, `null` để giữ tiến độ đang lưu.
 * @param openTtsPlayer `true` để mở luôn màn nghe toàn màn hình.
 * @return Route điều hướng tương ứng.
 */
private fun readerRouteFor(bookId: String, chapterIndex: Int?, openTtsPlayer: Boolean): String {
    val onlineNovelId = OnlineBookId.novelIdOrNull(bookId)
    if (onlineNovelId != null) {
        val chapterNumber = ((chapterIndex ?: 0) + 1).coerceAtLeast(1)
        return Screen.OnlineChapterReader.createRoute(
            novelId = onlineNovelId,
            chapterIndex = chapterNumber,
            openTtsPlayer = openTtsPlayer
        )
    }
    return Screen.Reader.createRoute(
        bookId = bookId,
        chapterIndex = chapterIndex,
        openTtsPlayer = openTtsPlayer
    )
}

/**
 * Chọn route mở một truyện tranh trong thư viện, dùng chung cho Kệ sách và tự mở sách gần nhất khi khởi động.
 *
 * Truyện online được lưu vào thư viện với ID tiền tố `ONLINE_COMIC_` và `filePath` là URL chương, nên phải mở
 * bằng Reader online từ tiến độ đã lưu; các truyện CBZ còn lại mở bằng Reader offline.
 *
 * @param context Context ứng dụng để đọc tiến độ truyện online.
 * @param bookId ID sách trong thư viện.
 * @return Route cần điều hướng, hoặc null nếu là truyện online nhưng không còn tiến độ để biết chương cần mở.
 */
private fun comicRouteFor(context: Context, bookId: String): String? {
    if (!bookId.startsWith(OnlineComicProgressStore.COMIC_BOOK_ID_PREFIX)) {
        return Screen.ComicReader.createRoute(bookId)
    }
    val comicKey = bookId.removePrefix(OnlineComicProgressStore.COMIC_BOOK_ID_PREFIX)
    val targetUrl = OnlineComicProgressStore(context).getProgressByComicKey(comicKey)?.chapterUrl
    return targetUrl?.takeIf { it.isNotBlank() }?.let {
        Screen.OnlineComicReader.createRoute(it, resumeProgress = true)
    }
}

sealed class Screen(val route: String) {
    object Reader : Screen(
        "reader/{bookId}?" +
            "${TtsOpenBookContract.NAV_ARGUMENT_CHAPTER_INDEX}=" +
            "{${TtsOpenBookContract.NAV_ARGUMENT_CHAPTER_INDEX}}&" +
            "${TtsOpenBookContract.NAV_ARGUMENT_OPEN_TTS_PLAYER}=" +
            "{${TtsOpenBookContract.NAV_ARGUMENT_OPEN_TTS_PLAYER}}&" +
            "${ReaderViewModel.ARG_START_LISTENING}={${ReaderViewModel.ARG_START_LISTENING}}&" +
            "${ReaderViewModel.ARG_LOCATOR}={${ReaderViewModel.ARG_LOCATOR}}"
    ) {
        /**
         * Tạo route mở Reader.
         *
         * @param bookId ID sách cần mở.
         * @param chapterIndex Chỉ số chương cần mở, `null` để mở lại chỗ đang đọc.
         * @param openTtsPlayer `true` để mở luôn màn hình nghe.
         * @param locator Vị trí trong [chapterIndex] (`epubpro:paragraph:N@F`), ví dụ từ dấu trang;
         *        bỏ qua khi không có [chapterIndex].
         * @param startListening `true` để mở màn hình nghe và phát ngay.
         * @return Route điều hướng đã mã hóa tham số.
         */
        fun createRoute(
            bookId: String,
            chapterIndex: Int? = null,
            openTtsPlayer: Boolean = false,
            locator: String? = null,
            startListening: Boolean = false
        ): String {
            val baseRoute = "reader/${Uri.encode(bookId)}"
            if (chapterIndex == null && !openTtsPlayer && !startListening) return baseRoute

            val safeChapterIndex = chapterIndex
                ?.takeIf { it >= 0 }
                ?: TtsOpenBookContract.NO_CHAPTER_OVERRIDE
            return "$baseRoute?" +
                "${TtsOpenBookContract.NAV_ARGUMENT_CHAPTER_INDEX}=$safeChapterIndex&" +
                "${TtsOpenBookContract.NAV_ARGUMENT_OPEN_TTS_PLAYER}=$openTtsPlayer&" +
                "${ReaderViewModel.ARG_START_LISTENING}=$startListening" +
                locator?.takeIf { it.isNotBlank() }
                    ?.let { "&${ReaderViewModel.ARG_LOCATOR}=${Uri.encode(it)}" }
                    .orEmpty()
        }
    }

    object Browser : Screen(
        "browser?${BrowserViewModel.ARG_URL}={${BrowserViewModel.ARG_URL}}&" +
            "${BrowserViewModel.ARG_RETURN_BOOK_ID}={${BrowserViewModel.ARG_RETURN_BOOK_ID}}"
    ) {
        /**
         * Tạo route mở trình duyệt tích hợp.
         *
         * @param url URL cần mở, null để mở trang trống.
         * @param returnBookId ID sách đang chờ chương kế; chương hiện ra sẽ được lưu vào sách rồi quay lại Reader.
         * @return Route điều hướng.
         */
        fun createRoute(url: String?, returnBookId: String? = null): String {
            if (url.isNullOrBlank()) return "browser"
            val base = "browser?${BrowserViewModel.ARG_URL}=${Uri.encode(url)}"
            return if (returnBookId == null) base else "$base&${BrowserViewModel.ARG_RETURN_BOOK_ID}=${Uri.encode(returnBookId)}"
        }
    }

    object OnlineComicReader : Screen("online_comic_reader?${OnlineComicReaderViewModel.ARG_CHAPTER_URL}={${OnlineComicReaderViewModel.ARG_CHAPTER_URL}}&${OnlineComicReaderViewModel.ARG_RESUME_PROGRESS}={${OnlineComicReaderViewModel.ARG_RESUME_PROGRESS}}") {
        /**
         * Tạo route mở chương truyện tranh trực tiếp hoặc tiếp tục từ tiến độ đã lưu.
         *
         * @param chapterUrl URL chương cần mở.
         * @param resumeProgress true nếu màn hình được mở từ Kệ sách để khôi phục tiến độ.
         * @return Route đã mã hóa tham số chương và chế độ khôi phục.
         */
        fun createRoute(chapterUrl: String, resumeProgress: Boolean = false): String =
            "online_comic_reader?${OnlineComicReaderViewModel.ARG_CHAPTER_URL}=${Uri.encode(chapterUrl)}&${OnlineComicReaderViewModel.ARG_RESUME_PROGRESS}=$resumeProgress"
    }

    object ComicReader : Screen("comic_reader/{${ComicReaderViewModel.ARG_BOOK_ID}}") {
        fun createRoute(bookId: String): String = "comic_reader/${Uri.encode(bookId)}"
    }

    object BookBible : Screen("book_bible/{sourceType}/{sourceId}/{chapterNumber}") {
        fun createRoute(sourceType: String, sourceId: String, chapterNumber: Int): String {
            return "book_bible/${Uri.encode(sourceType)}/${Uri.encode(sourceId)}/$chapterNumber"
        }
    }

    object Bookmark : Screen("bookmark/{bookId}") {
        fun createRoute(bookId: String) = "bookmark/${Uri.encode(bookId)}"
    }

    object Search : Screen("search/{${SearchViewModel.ARG_BOOK_ID}}?${SearchViewModel.ARG_QUERY}={${SearchViewModel.ARG_QUERY}}") {
        /**
         * Tạo route tìm trong nội dung một cuốn sách.
         *
         * @param bookId ID sách cần tìm.
         * @param query Từ khóa điền sẵn; rỗng để người đọc tự gõ.
         * @return Route đã mã hóa tham số.
         */
        fun createRoute(bookId: String, query: String = "") =
            "search/${Uri.encode(bookId)}?${SearchViewModel.ARG_QUERY}=${Uri.encode(query)}"
    }

    object Browse : Screen("browse")
    object OnlineNovelDetail : Screen("online_novel_detail/{novelId}") {
        fun createRoute(novelId: String) = "online_novel_detail/${Uri.encode(novelId)}"
    }
    object OnlineChapterReader : Screen(
        "online_chapter_reader/{novelId}/{chapterIndex}?" +
            "${TtsOpenBookContract.NAV_ARGUMENT_OPEN_TTS_PLAYER}={${TtsOpenBookContract.NAV_ARGUMENT_OPEN_TTS_PLAYER}}"
    ) {
        /**
         * Tạo route mở màn đọc chương truyện online.
         *
         * @param novelId Mã truyện trên server.
         * @param chapterIndex Số chương 1-based.
         * @param openTtsPlayer `true` để mở luôn màn nghe toàn màn hình.
         * @return Route điều hướng.
         */
        fun createRoute(novelId: String, chapterIndex: Int, openTtsPlayer: Boolean = false): String {
            val base = "online_chapter_reader/${Uri.encode(novelId)}/$chapterIndex"
            return if (openTtsPlayer) {
                "$base?${TtsOpenBookContract.NAV_ARGUMENT_OPEN_TTS_PLAYER}=true"
            } else {
                base
            }
        }
    }

    object Bookshelf : Screen("bookshelf")
    object StoryProgress : Screen("story_progress")
    object StoryReview : Screen("story_review/{bookId}") {
        fun createRoute(bookId: String): String = "story_review/${Uri.encode(bookId)}"
    }
    object Profile : Screen("profile")
    object ConvertDictionaries : Screen("convert_dictionaries")
    object Storage : Screen("storage")
    object Login : Screen("login")
    object AudioSettings : Screen("audio_settings")
    object ReadingDefaults : Screen("reading_defaults")
    object PageTurnControl : Screen("page_turn_control")
    object ContentFilter : Screen("content_filter")
}
