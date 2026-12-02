package com.epubpro.core.storage

import android.content.Context
import android.webkit.WebSettings
import com.epubpro.core.storage.worker.WebNovelDownloadScheduler
import com.epubpro.core.storage.worker.WebNovelDownloadWorker
import com.epubpro.core.storage.worker.WebViewPageLoader
import com.epubpro.core.storage.worker.fetchWebNovelPage
import com.epubpro.core.webnovel.ArticleExtractor
import com.epubpro.core.webnovel.NovelLandingDetector
import com.epubpro.core.webnovel.WebFetchException
import com.epubpro.core.webnovel.WebNovelSearchParser
import com.epubpro.core.webnovel.WebNovelSearchResult
import com.epubpro.core.webnovel.WebNovelUrls
import com.epubpro.core.webnovel.WebSearchForm
import com.epubpro.core.webnovel.isClientRenderedPage
import com.epubpro.domain.repository.BookRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.net.URI
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Trang web không có ô tìm kiếm mà ứng dụng dùng được. */
class WebSearchUnsupportedException : IllegalStateException("No usable search form")

/** Cách mở một truyện tìm được. */
sealed interface WebNovelOpenTarget {
    /** Truyện đã có trong thư viện. */
    data class Saved(val chapter: SavedWebChapter) : WebNovelOpenTarget

    /** Đang tải các chương đầu; theo dõi bằng ID tác vụ. */
    data class Downloading(val workId: UUID) : WebNovelOpenTarget

    /** Không tự xác định được chương đầu hoặc trang chặn truy cập tự động: cần mở bằng trình duyệt. */
    data class NeedsBrowser(val url: String) : WebNovelOpenTarget
}

/**
 * Tìm truyện trên các trang web và mở truyện tìm được bằng Reader.
 */
@Singleton
class WebNovelSearchRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val siteStore: WebNovelSearchSiteStore,
    private val sources: WebNovelSourceStore,
    private val books: BookRepository,
    private val library: WebNovelLibrary,
    private val preferences: WebNovelPreferencesStore,
    private val scheduler: WebNovelDownloadScheduler,
    private val pageLoader: WebViewPageLoader,
    private val aliases: WebNovelSiteAliasStore
) {
    /** User-Agent của WebView để cookie chống bot đã vượt trong trình duyệt còn hiệu lực. */
    private val userAgent: String by lazy {
        runCatching { WebSettings.getDefaultUserAgent(context) }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: WebNovelDownloadWorker.DEFAULT_USER_AGENT
    }

    /**
     * Danh sách trang tìm kiếm, gồm cả trang của các truyện đã lưu.
     *
     * @return Các trang theo thứ tự hiển thị.
     */
    suspend fun sites(): List<WebSearchSite> = withContext(Dispatchers.IO) {
        siteStore.addFromSavedNovels(books.getAllBooks().first().mapNotNull { sources.get(it.id)?.startUrl })
        siteStore.getSites()
    }

    /**
     * Tìm truyện trên một trang.
     *
     * @param site Trang web.
     * @param query Từ khóa.
     * @return Các truyện tìm được, rỗng nếu không có.
     * @throws WebSearchUnsupportedException Nếu trang không có ô tìm kiếm dùng được.
     * @throws WebFetchException Nếu không tải được trang.
     */
    suspend fun search(site: WebSearchSite, query: String): List<WebNovelSearchResult> = withContext(Dispatchers.IO) {
        val template = site.template ?: discover(site.baseUrl).also { siteStore.put(site.copy(template = it)) }
        val url = WebSearchForm.buildUrl(template, query)
        val body = fetchWebNovelPage(url, userAgent)
        if (body.trimStart().startsWith("{")) return@withContext parseJsonResults(body, site.baseUrl, query)
        val direct = WebNovelSearchParser.parse(body, url, query)
        if (direct.isNotEmpty() || !isClientRenderedPage(body)) return@withContext direct
        // Trang chỉ trả khung, kết quả do JavaScript vẽ: đọc bằng WebView như trình duyệt.
        val rendered = pageLoader.load(url) { html -> WebNovelSearchParser.parse(html, url, query).isNotEmpty() }
        WebNovelSearchParser.parse(rendered, url, query)
    }

    /**
     * Trang nên mở trong trình duyệt để tìm tay khi không tìm tự động được.
     *
     * @param site Trang web.
     * @param query Từ khóa.
     * @return URL kết quả tìm kiếm, hoặc trang chủ nếu trang dùng API hay chưa có mẫu tìm kiếm.
     */
    fun browserUrl(site: WebSearchSite, query: String): String =
        site.template?.takeIf { "/api/" !in it }?.let { WebSearchForm.buildUrl(it, query) } ?: site.baseUrl

    /**
     * Thêm trang tìm kiếm mới sau khi kiểm tra trang có ô tìm kiếm.
     *
     * @param address Địa chỉ người dùng nhập.
     * @throws IllegalArgumentException Nếu địa chỉ không hợp lệ.
     * @throws WebSearchUnsupportedException Nếu trang không có ô tìm kiếm dùng được.
     * @throws WebFetchException Nếu không tải được trang.
     */
    suspend fun addSite(address: String) {
        val home = requireNotNull(siteStore.homeOf(address)) { "Invalid address" }
        siteStore.put(WebSearchSite(home, discover(home)))
    }

    /**
     * Thêm trang đang duyệt vào danh sách tìm kiếm với mẫu đã dò sẵn từ nội dung trang, không cần tải lại.
     *
     * @param pageUrl URL trang đang duyệt.
     * @param template Mẫu URL tìm kiếm.
     * @return true nếu địa chỉ hợp lệ và đã thêm.
     */
    suspend fun addDetectedSite(pageUrl: String, template: String): Boolean = withContext(Dispatchers.IO) {
        val home = siteStore.homeOf(pageUrl) ?: return@withContext false
        siteStore.put(WebSearchSite(home, template))
        true
    }

    /**
     * Kiểm tra trang đã có trong danh sách và đã tìm được.
     *
     * @param pageUrl URL trang đang duyệt.
     * @return true nếu đã có.
     */
    suspend fun isSearchable(pageUrl: String): Boolean = withContext(Dispatchers.IO) {
        val host = WebNovelUrls.siteOf(pageUrl)
        siteStore.getSites().any { it.host == host && it.template != null }
    }

    /**
     * Bật hoặc tắt một trang khi tìm.
     *
     * @param site Trang web.
     * @param enabled true để dùng.
     */
    fun setSiteEnabled(site: WebSearchSite, enabled: Boolean) = siteStore.put(site.copy(enabled = enabled))

    /**
     * Xóa một trang khỏi danh sách.
     *
     * @param site Trang web.
     */
    fun removeSite(site: WebSearchSite) = siteStore.remove(site.host)

    /**
     * Chuyển một trang sang tên miền mới khi site đổi địa chỉ: truyện đã lưu tải tiếp từ địa chỉ mới, chương cũ vẫn
     * được nhận ra là đã có, và tìm kiếm dùng địa chỉ mới.
     *
     * @param site Trang đang dùng tên miền cũ.
     * @param address Địa chỉ hoặc tên miền mới.
     * @return Số truyện đã lưu được chuyển.
     * @throws IllegalArgumentException Nếu địa chỉ mới không hợp lệ.
     */
    suspend fun renameSite(site: WebSearchSite, address: String): Int = withContext(Dispatchers.IO) {
        val home = requireNotNull(siteStore.homeOf(address)) { "Invalid address" }
        val newHost = requireNotNull(runCatching { URI(home).host }.getOrNull()) { "Invalid address" }
            .lowercase().removePrefix("www.")
        val oldHost = site.host
        require(oldHost.isNotEmpty()) { "Invalid site" }
        if (newHost == oldHost) return@withContext 0
        aliases.rename(oldHost, newHost)
        siteStore.replaceHost(oldHost, newHost)
        sources.replaceHost(oldHost, newHost)
    }

    /**
     * Chuẩn bị mở truyện: mở lại nếu đã lưu, nếu chưa thì tìm chương đầu và bắt đầu tải.
     *
     * @param result Truyện tìm được.
     * @return Cách mở truyện.
     */
    suspend fun open(result: WebNovelSearchResult): WebNovelOpenTarget = withContext(Dispatchers.IO) {
        findSavedNovel(result.url)?.let { return@withContext WebNovelOpenTarget.Saved(it) }
        val html = try {
            fetchWebNovelPage(result.url, userAgent)
        } catch (_: WebFetchException) {
            return@withContext WebNovelOpenTarget.NeedsBrowser(result.url)
        }
        val landing = NovelLandingDetector.detect(html, result.url)
        val firstChapterUrl = landing?.firstChapter?.url
            // Không phải trang giới thiệu: có thể chính là trang chương duy nhất (truyện ngắn).
            ?: result.url.takeIf { landing == null && ArticleExtractor.extract(html, result.url)?.links?.next != null }
            ?: return@withContext WebNovelOpenTarget.NeedsBrowser(result.url)
        library.findSavedChapter(firstChapterUrl)?.let {
            // Mở theo tiến độ đang đọc, không nhảy về chương 1.
            return@withContext WebNovelOpenTarget.Saved(it.copy(chapterIndex = null))
        }
        val batchSize = preferences.preferences.value.batchSize
        WebNovelOpenTarget.Downloading(scheduler.enqueue(firstChapterUrl, batchSize, result.title, userAgent))
    }

    /**
     * Tìm sách đã lưu có chương nằm trong thư mục của trang giới thiệu; ưu tiên sách đọc gần nhất.
     *
     * @param landingUrl URL trang giới thiệu.
     * @return Sách đã lưu, hoặc null.
     */
    private suspend fun findSavedNovel(landingUrl: String): SavedWebChapter? =
        books.getAllBooks().first().firstOrNull { book ->
            val start = sources.get(book.id)?.startUrl ?: return@firstOrNull false
            WebNovelUrls.siteOf(start) == WebNovelUrls.siteOf(landingUrl) && WebNovelUrls.isAncestor(landingUrl, start)
        }?.let { SavedWebChapter(it.id, null) }

    /**
     * Dò ô tìm kiếm trên trang chủ.
     *
     * @param baseUrl URL trang chủ.
     * @return Mẫu URL tìm kiếm.
     * @throws WebSearchUnsupportedException Nếu không có ô tìm kiếm dùng được.
     * @throws WebFetchException Nếu không tải được trang.
     */
    private suspend fun discover(baseUrl: String): String =
        WebSearchForm.detect(fetchWebNovelPage(baseUrl, userAgent), baseUrl) ?: throw WebSearchUnsupportedException()
}

/**
 * Đọc kết quả từ API JSON dạng `{"items":[{"title","slug","image_url"}]}` (truyendich.space).
 *
 * @param json Nội dung phản hồi.
 * @param baseUrl URL trang chủ, kết thúc bằng `/`.
 * @param query Từ khóa.
 * @return Các truyện, rỗng nếu định dạng không đúng.
 */
internal fun parseJsonResults(json: String, baseUrl: String, query: String): List<WebNovelSearchResult> {
    val items = runCatching { JSONObject(json).optJSONArray("items") }.getOrNull() ?: JSONArray()
    val home = baseUrl.trimEnd('/')
    val results = (0 until items.length()).mapNotNull { index ->
        val item = items.optJSONObject(index) ?: return@mapNotNull null
        val slug = item.textOrNull("slug") ?: return@mapNotNull null
        val title = item.textOrNull("title") ?: return@mapNotNull null
        val image = item.textOrNull("image_url")
        WebNovelSearchResult(
            title = title,
            url = "$home/doc-truyen/$slug",
            author = item.textOrNull("author"),
            coverUrl = image?.let { if (it.startsWith("http")) it else home + "/" + it.trimStart('/') }
        )
    }
    return WebNovelSearchParser.rank(results, query)
}

/**
 * Đọc trường chuỗi, coi null và rỗng là không có.
 *
 * @receiver Đối tượng JSON.
 * @param name Tên trường.
 * @return Chuỗi hoặc null.
 */
private fun JSONObject.textOrNull(name: String): String? =
    if (isNull(name)) null else optString(name).trim().takeIf { it.isNotEmpty() }
