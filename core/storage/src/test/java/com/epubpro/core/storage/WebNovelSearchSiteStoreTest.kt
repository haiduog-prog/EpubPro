package com.epubpro.core.storage

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** Kiểm tra danh sách trang tìm kiếm và đọc kết quả API. */
class WebNovelSearchSiteStoreTest {
    private val store = WebNovelSearchSiteStore(
        mock<Context>().also { whenever(it.getSharedPreferences(any(), any())).thenReturn(InMemoryPreferences()) }
    )

    /** Địa chỉ được rút gọn về trang chủ; địa chỉ sai bị từ chối. */
    @Test
    fun homeOfNormalizesAddress() {
        assertEquals("https://truyen.com/", store.homeOf(" Truyen.com/abc?x=1 "))
        assertEquals("http://a.com/", store.homeOf("http://a.com/b/c"))
        assertNull(store.homeOf("file:///etc/passwd"))
        assertNull(store.homeOf("khong hop le"))
    }

    /** Trang cùng tên miền được cập nhật thay vì thêm trùng. */
    @Test
    fun putReplacesSameHost() {
        val count = store.getSites().size
        store.put(WebSearchSite("https://www.truyenfull.io.vn/", "t", enabled = false))
        assertEquals(count, store.getSites().size)
        assertFalse(store.getSites().first { it.host == "truyenfull.io.vn" }.enabled)
    }

    /** Trang của truyện đã lưu được thêm một lần; trang đã xóa không tự quay lại. */
    @Test
    fun savedNovelSitesAreAddedUnlessRemoved() {
        store.addFromSavedNovels(listOf("https://b.com/x/1", "https://www.b.com/y/2"))
        assertEquals(1, store.getSites().count { it.host == "b.com" })
        store.remove("b.com")
        store.addFromSavedNovels(listOf("https://b.com/x/1"))
        assertTrue(store.getSites().none { it.host == "b.com" })
    }

    /** Người dùng cũ đã có danh sách riêng vẫn nhận nguồn mặc định mới; nguồn mặc định đã xóa không quay lại. */
    @Test
    fun newDefaultsReachExistingUsers() {
        store.remove("khotruyenchu.fun")
        assertTrue(store.getSites().none { it.host == "khotruyenchu.fun" })
        val context = mock<Context>()
        val prefs = InMemoryPreferences()
        prefs.edit().putString("sites", "[{\"base\":\"https://b.com/\",\"template\":\"t\",\"enabled\":true}]").apply()
        whenever(context.getSharedPreferences(any(), any())).thenReturn(prefs)
        val hosts = WebNovelSearchSiteStore(context).getSites().map { it.host }
        assertEquals("b.com", hosts.first())
        assertTrue("khotruyenchu.fun" in hosts)
    }

    /** Kết quả API thành truyện với URL và bìa tuyệt đối; dữ liệu lạ không gây lỗi. */
    @Test
    fun parsesJsonResults() {
        val json = """{"items":[{"title":"Khác","slug":"khac","image_url":null},{"title":"Đấu Phá","slug":"dau-pha","image_url":"/i/1.jpg"},{"title":"x"}]}"""
        val results = parseJsonResults(json, "https://t.com/", "dau pha")
        assertEquals(listOf("https://t.com/doc-truyen/dau-pha", "https://t.com/doc-truyen/khac"), results.map { it.url })
        assertEquals("https://t.com/i/1.jpg", results.first().coverUrl)
        assertTrue(parseJsonResults("{}", "https://t.com/", "x").isEmpty())
        assertTrue(parseJsonResults("{hong", "https://t.com/", "x").isEmpty())
    }
}
