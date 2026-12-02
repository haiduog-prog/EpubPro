package com.epubpro.core.storage

import android.content.Context
import com.epubpro.core.webnovel.WebNovelUrls
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** Kiểm thử đổi tên miền của site truyện: dữ liệu đã lưu chuyển sang địa chỉ mới, chương cũ vẫn được nhận ra. */
class WebNovelSiteRenameTest {
    private val context = mock<Context>().also { whenever(it.getSharedPreferences(any(), any())).thenAnswer { InMemoryPreferences() } }
    private val aliases = WebNovelSiteAliasStore(context)
    private val sources = WebNovelSourceStore(context)
    private val sites = WebNovelSearchSiteStore(context)

    /** Bảng tên miền là trạng thái dùng chung của [WebNovelUrls]; trả về rỗng để không ảnh hưởng test khác. */
    @After
    fun resetAliases() = WebNovelUrls.setHostAliases(emptyMap())

    /** Sau khi đổi, URL tên miền cũ được tải bằng tên miền mới và được coi là cùng chương. */
    @Test
    fun oldUrlsResolveToNewHost() {
        aliases.rename("lacatruyen.email", "lacatruyen.net")

        assertEquals("https://lacatruyen.net/chapter/a?x=1#p", WebNovelUrls.withCurrentHost("https://www.lacatruyen.email/chapter/a?x=1#p"))
        assertEquals(WebNovelUrls.chapterKey("https://lacatruyen.net/chapter/a"), WebNovelUrls.chapterKey("https://lacatruyen.email/chapter/a/"))
        assertTrue(WebNovelUrls.isSameSite("lacatruyen.email", "www.lacatruyen.net"))
        assertEquals("https://other.com/a", WebNovelUrls.withCurrentHost("https://other.com/a"))
    }

    /** Đổi nhiều lần: tên miền cũ nhất trỏ thẳng tới địa chỉ mới nhất; đổi ngược về không tạo vòng. */
    @Test
    fun chainedRenamesStayConsistent() {
        aliases.rename("a.com", "b.com")
        aliases.rename("b.com", "c.com")
        assertEquals("https://c.com/x", WebNovelUrls.withCurrentHost("https://a.com/x"))

        aliases.rename("c.com", "a.com")
        assertEquals("https://a.com/x", WebNovelUrls.withCurrentHost("https://b.com/x"))
        assertEquals("https://a.com/x", WebNovelUrls.withCurrentHost("https://a.com/x"))
    }

    /** Nguồn truyện và chương kế đã biết chuyển sang tên miền mới; tra theo URL cũ vẫn ra. */
    @Test
    fun movesSavedSourcesAndSearchSites() {
        sources.save("book", WebNovelSource("https://lacatruyen.email/chapter/c1", "https://lacatruyen.email/chapter/c9", null))
        sources.save("other", WebNovelSource("https://khac.vn/c1", "https://khac.vn/c2", null))
        sources.saveNextUrl("book", "https://lacatruyen.email/chapter/c9", "https://lacatruyen.email/chapter/c10")

        aliases.rename("lacatruyen.email", "lacatruyen.net")
        assertEquals(1, sources.replaceHost("lacatruyen.email", "lacatruyen.net"))
        sites.replaceHost("lacatruyen.email", "lacatruyen.net")

        assertEquals(
            WebNovelSource("https://lacatruyen.net/chapter/c1", "https://lacatruyen.net/chapter/c9", null),
            sources.get("book")
        )
        assertEquals("https://khac.vn/c1", sources.get("other")?.startUrl)
        assertEquals("https://lacatruyen.net/chapter/c10", sources.getNextUrl("book", "https://lacatruyen.email/chapter/c9"))
        assertEquals("book", sources.findBookByStartUrl("https://lacatruyen.email/chapter/c1"))
        val moved = sites.getSites().filter { it.host == "lacatruyen.net" }
        assertEquals(listOf(WebSearchSite("https://lacatruyen.net/", "https://lacatruyen.net/search?s={q}")), moved)
        assertNull(sites.getSites().firstOrNull { it.baseUrl.contains("lacatruyen.email") })
    }
}
