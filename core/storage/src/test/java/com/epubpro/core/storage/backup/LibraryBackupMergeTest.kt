package com.epubpro.core.storage.backup

import com.epubpro.domain.model.CharacterVoice
import com.epubpro.core.storage.WebNovelSource
import com.epubpro.domain.model.AiRule
import com.epubpro.domain.model.AiRuleAction
import com.epubpro.domain.model.AiRuleScope
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.BookSourceFormat
import com.epubpro.domain.model.Bookmark
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.BookPoint
import com.epubpro.domain.model.BookVoiceProfile
import com.epubpro.domain.model.ListeningPlace
import com.epubpro.domain.model.NarratorVoice
import com.epubpro.domain.model.ContentFilterRule
import com.epubpro.domain.model.Highlight
import com.epubpro.domain.model.ReadChapter
import com.epubpro.domain.model.ReadRange
import com.epubpro.domain.model.ReadingProgress
import java.text.Normalizer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm tra định dạng file sao lưu và cách gộp dữ liệu đọc vào kệ sách. */
class LibraryBackupMergeTest {

    /** Ghi rồi đọc lại phải ra đúng dữ liệu, kể cả ghi chú trống và quy tắc bỏ từ. */
    @Test
    fun codecKeepsEveryField() {
        val item = BackedUpBook(
            book = book("a.epub").copy(filePath = "", coverPath = "https://x.vn/bia.jpg", onlineNovelId = "n1"),
            fileEntry = "books/0.epub",
            fileSize = 12L,
            coverEntry = "covers/0.jpg",
            progress = progress("a.epub", chapter = 3, updatedAt = 50L),
            bookmarks = listOf(bookmark("b1", "a.epub", 1)),
            highlights = listOf(highlight("h1", "a.epub", 2, note = null), highlight("h2", "a.epub", 4, note = "Ghi chú \"hay\"")),
            rules = listOf(AiRule("r1", AiRuleScope.BOOK, "a.epub", "x", AiRuleAction.entries.first(), "", true, 9L)),
            convertNames = listOf("张三" to "Trương Tam"),
            isConvertEnabled = true,
            webSource = WebNovelSource("https://x.vn/1", "https://x.vn/9", null),
            contentKey = "epub:ab12",
            firstChapters = listOf("Chương 1", "Chương 2"),
            readChapters = listOf(
                ReadChapter(1, "Chương 2", listOf(ReadRange(0.0, 3.5), ReadRange(9.25, ReadRange.CHAPTER_END))),
                ReadChapter(7, "", listOf(ReadRange.WHOLE_CHAPTER))
            ),
            chapterCodes = mapOf(1 to "0a1b-2c")
        )
        val backup = LibraryBackup(
            createdAt = 77L,
            books = listOf(item),
            globalRules = listOf(AiRule("g1", AiRuleScope.GLOBAL, null, "y", AiRuleAction.entries.last(), null, false, 1L)),
            readerSettings = JSONObject().put("font_size_sp", 21.5),
            contentFilter = ContentFilterPreferences(
                true,
                listOf(
                    ContentFilterRule(pattern = "HP", replacement = "hát pê", isSpeechOnly = true),
                    ContentFilterRule(pattern = "www", isRegex = true, isEnabled = false)
                )
            )
        )

        val decoded = LibraryBackupCodec.decode(LibraryBackupCodec.encode(backup))

        assertEquals(backup.books, decoded.books)
        assertEquals(backup.globalRules, decoded.globalRules)
        assertEquals(77L, decoded.createdAt)
        assertEquals(21.5, decoded.readerSettings!!.getDouble("font_size_sp"), 0.0)
        // Mã quy tắc không nằm trong file sao lưu nên so sánh phần còn lại.
        assertEquals(
            backup.contentFilter.rules.map { it.copy(id = "") },
            decoded.contentFilter.rules.map { it.copy(id = "") }
        )
    }

    /** Dữ liệu nghe đi và về đủ; bản sao lưu cũ không có các trường này vẫn đọc được, mục hỏng chỉ mất riêng nó. */
    @Test
    fun codecKeepsListeningData() {
        val place = ListeningPlace("a.epub", BookPoint(3, 7, 0.25f), 0.5f, 20, 60L, BookPoint(3, 1))
        val voice = BookVoiceProfile(NarratorVoice(true, "vi", "vieneu:a"), speed = 1.5f, readsWithEmotion = false)
        val reading = ContentFilterRule(pattern = "HP", replacement = "hát pê", isSpeechOnly = true)
        val item = BackedUpBook(
            book("a.epub").copy(filePath = ""), listening = place, voice = voice, pronunciations = listOf(reading)
        )
        val online = OnlineListening("online:n1", place.copy(bookId = "online:n1", sleepTimerStart = null), null, listOf(reading))
        // Mã quy tắc không nằm trong bản sao lưu nên mỗi lần đọc lại một khác.
        val withoutIds = { items: List<OnlineListening> ->
            items.map { item -> item.copy(pronunciations = item.pronunciations.map { it.copy(id = "") }) }
        }
        val backup = LibraryBackup(
            1L, listOf(item), contentFilter = ContentFilterPreferences(false, emptyList(), true),
            onlineListening = listOf(online)
        )
        val json = JSONObject(LibraryBackupCodec.encode(backup))

        val decoded = LibraryBackupCodec.decode(json.toString())
        val decodedItem = decoded.books.single()
        assertEquals(place to voice, decodedItem.listening to decodedItem.voice)
        assertEquals(listOf(reading.copy(id = "")), decodedItem.pronunciations.map { it.copy(id = "") })
        assertEquals(withoutIds(listOf(online)), withoutIds(decoded.onlineListening))
        assertEquals(false to true, decoded.contentFilter.run { isFilterEnabled to isPronunciationEnabled })
        // Bản ứng dụng cũ chỉ đọc "filter", nên cách đọc riêng của sách không được nằm trong đó.
        assertEquals(0, json.getJSONObject("filter").getJSONArray("rules").length())

        json.getJSONArray("online").put(JSONObject().put("id", "../x")).put(3)
        json.getJSONArray("books").getJSONObject(0).put("listening", JSONObject().put("at", 5))
        val damaged = LibraryBackupCodec.decode(json.toString())
        assertEquals(withoutIds(listOf(online)), withoutIds(damaged.onlineListening))
        assertNull(damaged.books.single().listening)

        val saved = json.getJSONArray("books").getJSONObject(0)
        listOf("listening", "voice", "pronunciations").forEach { saved.remove(it) }
        json.remove("online")
        json.getJSONObject("filter").put("enabled", true).remove("pronunciationEnabled")
        val old = LibraryBackupCodec.decode(json.toString())
        assertEquals(item.copy(listening = null, voice = null, pronunciations = emptyList()), old.books.single())
        assertEquals(true, old.contentFilter.isPronunciationEnabled)
    }

    /** Sách ở máy này ít chương hơn thì không lấy chỗ nghe nằm ngoài sách. */
    @Test
    fun listeningPlaceOutsideTheBookIsDropped() {
        val place = ListeningPlace("a", BookPoint(3, 7), 0.5f, 20, 60L)

        assertNull(newerListeningPlace(place, null, "b", totalChapters = 3))
        assertEquals(place.copy(bookId = "b"), newerListeningPlace(place, null, "b", totalChapters = 4))
        assertNull(newerListeningPlace(place, place, "b", totalChapters = 4))
    }

    /** Đường dẫn trong máy và User-Agent không được lọt vào file sao lưu. */
    @Test
    fun codecDropsUserAgent() {
        val item = BackedUpBook(
            book = book("a.epub").copy(filePath = ""),
            webSource = WebNovelSource("https://x.vn/1", "https://x.vn/9", "Mozilla SecretAgent")
        )

        assertEquals(false, LibraryBackupCodec.encode(LibraryBackup(1L, listOf(item))).contains("SecretAgent"))
    }

    /** File lạ, file của phiên bản mới hơn phải bị từ chối bằng lỗi riêng. */
    @Test
    fun codecRejectsForeignFiles() {
        assertThrows(NotALibraryBackupException::class.java) { LibraryBackupCodec.decode("khong phai json") }
        assertThrows(NotALibraryBackupException::class.java) { LibraryBackupCodec.decode("{\"app\":\"khac\"}") }
        assertThrows(NewerLibraryBackupException::class.java) {
            LibraryBackupCodec.decode("{\"app\":\"epubpro-library\",\"version\":99}")
        }
    }

    /** Mã sách có đường dẫn bị bỏ; một dấu trang hỏng không làm mất các dấu trang còn lại. */
    @Test
    fun codecSkipsBrokenItems() {
        val good = JSONObject(LibraryBackupCodec.encode(LibraryBackup(1L, listOf(
            BackedUpBook(book("a.epub").copy(filePath = ""), bookmarks = listOf(bookmark("b1", "a.epub", 1)))
        ))))
        val books = good.getJSONArray("books")
        books.getJSONObject(0).getJSONArray("bookmarks").put(JSONObject().put("id", "thieu")).put(3)
        books.put(JSONObject().put("id", "../../databases/x").put("title", "Xấu"))
        books.put(JSONObject().put("title", "Thiếu mã"))
        books.put(JSONArray())

        val decoded = LibraryBackupCodec.decode(good.toString())

        assertEquals(listOf("a.epub"), decoded.books.map { it.book.id })
        assertEquals(listOf("b1"), decoded.books.single().bookmarks.map { it.id })
    }

    /** Giọng nhân vật đi và về đủ; bản cũ không có trường này vẫn đọc được, mục hỏng chỉ mất riêng mục đó. */
    @Test
    fun codecKeepsVoiceCast() {
        val cast = listOf(CharacterVoice("Lâm Phong", listOf("Phong ca"), "vieneu:a"), CharacterVoice("Tô Nhi"))
        val item = BackedUpBook(book("a.epub").copy(filePath = ""), voiceCast = cast)
        val json = JSONObject(LibraryBackupCodec.encode(LibraryBackup(1L, listOf(item))))

        assertEquals(cast, LibraryBackupCodec.decode(json.toString()).books.single().voiceCast)

        val saved = json.getJSONArray("books").getJSONObject(0)
        saved.getJSONArray("cast").put(JSONObject().put("voice", "x")).put(3)
        assertEquals(cast, LibraryBackupCodec.decode(json.toString()).books.single().voiceCast)
        saved.remove("cast")
        assertEquals(emptyList<CharacterVoice>(), LibraryBackupCodec.decode(json.toString()).books.single().voiceCast)
    }

    /** Khôi phục chỉ thêm người còn thiếu; tên so theo NFC, không kể hoa thường, kể cả qua cách gọi khác. */
    @Test
    fun voiceCastOnlyAddsMissingPeople() {
        val current = listOf(CharacterVoice("Lâm Phong", listOf("Phong ca"), "vieneu:a"))
        val incoming = listOf(
            CharacterVoice(Normalizer.normalize("lâm phong", Normalizer.Form.NFD), voiceId = "vieneu:b"),
            CharacterVoice("Phong Ca", voiceId = "vieneu:b"),
            CharacterVoice("Tô Nhi", voiceId = "vieneu:c")
        )

        assertEquals(current + incoming.last(), mergeVoiceCast(current, incoming))
        assertEquals(current + incoming.last(), mergeVoiceCast(mergeVoiceCast(current, incoming), incoming))
    }

    /** Trùng mã thắng trùng tên; tên so không kể hoa thường, khoảng trắng, cách tổ hợp dấu; khác loại thì không ghép. */
    @Test
    fun booksMatchByIdThenByName() {
        val shelf = listOf(
            book("moi.epub", title = "Đấu Phá  thương khung", author = "TÀM ĐẬU"),
            book("a.epub", title = "Tên đã đổi")
        )
        val decomposed = java.text.Normalizer.normalize("đấu phá Thương Khung", java.text.Normalizer.Form.NFD)

        val match = matchBackupToShelf(
            listOf(
                book("cu.epub", title = decomposed, author = "Tàm Đậu"),
                book("a.epub", title = "Tên cũ"),
                book("tranh.cbz", title = "Đấu phá thương khung", author = "Tàm Đậu").copy(sourceFormat = BookSourceFormat.CBZ),
                book("la.epub", title = "Sách lạ")
            ).map { BackedUpBook(it) },
            shelf,
            emptyMap()
        )

        assertEquals(mapOf("a.epub" to "a.epub"), match.same.mapValues { it.value.id })
        assertEquals(mapOf("cu.epub" to "moi.epub"), match.named.mapValues { it.value.id })
        assertTrue(match.unsure.isEmpty())
    }

    /** Trùng nội dung thì ghép dù khác tên; trùng tên mà khác nội dung, khác số chương hoặc có nhiều cuốn thì phải hỏi. */
    @Test
    fun differentEditionsWithOneNameAreAsked() {
        val shelf = listOf(
            book("x.epub", title = "Đổi tên"),
            book("ban-khac.epub", title = "Tiên Nghịch"),
            book("ngan.epub", title = "Cầu Ma", chapters = 10),
            book("hai-1.epub", title = "Hai bản"),
            book("hai-2.epub", title = "Hai bản")
        )
        val match = matchBackupToShelf(
            listOf(
                BackedUpBook(book("cu-x.epub", title = "Tên cũ"), contentKey = "k1"),
                BackedUpBook(book("cu-tn.epub", title = "Tiên Nghịch"), contentKey = "k2"),
                BackedUpBook(book("cu-cm.epub", title = "Cầu Ma", chapters = 50)),
                BackedUpBook(book("cu-hai.epub", title = "Hai bản"))
            ),
            shelf,
            mapOf("x.epub" to "k1", "ban-khac.epub" to "k9")
        )

        assertEquals(mapOf("cu-x.epub" to "x.epub"), match.same.mapValues { it.value.id })
        assertTrue(match.named.isEmpty())
        assertEquals(
            mapOf(
                "cu-tn.epub" to listOf("ban-khac.epub"),
                "cu-cm.epub" to listOf("ngan.epub"),
                "cu-hai.epub" to listOf("hai-1.epub", "hai-2.epub")
            ),
            match.unsure.mapValues { (_, books) -> books.map { it.id } }
        )
    }

    /** Khoảng hỏng không được biến thành đã đọc cả chương. */
    @Test
    fun brokenReadRangesAreDropped() {
        val json = JSONObject(LibraryBackupCodec.encode(LibraryBackup(1L, listOf(BackedUpBook(book("a.epub"))))))
        json.getJSONArray("books").getJSONObject(0).put(
            "read",
            org.json.JSONArray(
                """[{"chapter":1,"ranges":[["x"],[5,2],[1,4],[3,6]]},{"chapter":2,"ranges":[[]]},{"chapter":-1,"ranges":[[0]]},
                    {"ranges":[[0]]}]"""
            )
        )

        assertEquals(
            listOf(ReadChapter(1, "", listOf(ReadRange(1.0, 6.0)))),
            LibraryBackupCodec.decode(json.toString()).books.single().readChapters
        )
    }

    /** Chỗ đọc trong máy mới hơn thì giữ; cũ hơn thì lấy chỗ trong bản sao lưu. */
    @Test
    fun newerProgressWins() {
        val item = BackedUpBook(book("a.epub"), progress = progress("a.epub", chapter = 5, updatedAt = 100L))

        fun merged(current: ReadingProgress?) =
            planPlaceMerge(item, book("b.epub"), current, emptyList(), emptyList()).progress

        assertNull(merged(progress("b.epub", chapter = 1, updatedAt = 101L)))
        assertEquals(5, merged(progress("b.epub", chapter = 9, updatedAt = 99L))?.chapterIndex)
        assertEquals("b.epub", merged(null)?.bookId)
    }

    /** Chương web tải lại làm dời vị trí nhưng giữ mã: bản trong máy (ghi chú mới, chỗ mới) thắng bản sao lưu. */
    @Test
    fun movedPlacesKeepTheirNewNotes() {
        val item = BackedUpBook(
            book("a.epub"),
            bookmarks = listOf(bookmark("m", "a.epub", 1)),
            highlights = listOf(highlight("h", "a.epub", 2, note = "cũ"), highlight("da-xoa", "a.epub", 3, note = "x"))
        )
        val movedMark = item.bookmarks.single().copy(cfi = "cho-moi")
        val movedNote = item.highlights.first().copy(startCfi = "moi", endCfi = "moi2", note = "vừa sửa")

        val merge = planPlaceMerge(item, book("a.epub"), null, listOf(movedMark), listOf(movedNote))

        assertTrue(merge.bookmarks.isEmpty())
        assertEquals("Mục đã xóa khỏi máy vẫn lấy lại được", listOf("da-xoa"), merge.highlights.map { it.id })
    }

    /** Quy tắc đã sửa mẫu sau lần sao lưu không bị thêm lại thành hai quy tắc trùng mã. */
    @Test
    fun editedFilterRulesAreNotDuplicated() {
        val old = ContentFilterRule(id = "q", pattern = "cũ")
        val current = ContentFilterPreferences(true, listOf(old.copy(pattern = "mới", bookId = "a.epub")))

        assertEquals(current.rules, mergeFilters(current, ContentFilterPreferences(true, listOf(old))).rules)
        val other = mergeFilters(current, ContentFilterPreferences(true, listOf(old.copy(bookId = "b.epub")))).rules
        assertEquals(listOf("mới", "cũ"), other.map { it.pattern })
        assertEquals(2, other.map { it.id }.toSet().size)
    }

    /** Khôi phục lần hai không nhân đôi; chỗ nằm ngoài sách bị bỏ; gắn sang bản khác thì đổi mã. */
    @Test
    fun placesAreAddedOnce() {
        val item = BackedUpBook(
            book("a.epub"),
            progress = progress("a.epub", chapter = 40, updatedAt = 1L),
            bookmarks = listOf(bookmark("b1", "a.epub", 1), bookmark("b2", "a.epub", 2), bookmark("b3", "a.epub", 40)),
            highlights = listOf(highlight("h1", "a.epub", 3, note = "cũ"))
        )
        val target = book("b.epub", chapters = 10)

        val first = planPlaceMerge(item, target, null, listOf(bookmark("khac", "b.epub", 1)), emptyList())
        val second = planPlaceMerge(item, target, null, first.bookmarks + bookmark("khac", "b.epub", 1), first.highlights)

        assertNull(first.progress)
        assertEquals(listOf(2), first.bookmarks.map { it.chapterIndex })
        assertEquals("b.epub", first.bookmarks.single().bookId)
        assertNotEquals("b2", first.bookmarks.single().id)
        assertEquals("cũ", first.highlights.single().note)
        assertEquals(PlaceMerge(null, emptyList(), emptyList()), second)
    }

    /** Vẫn là cuốn sách đó thì dấu trang giữ mã cũ. */
    @Test
    fun sameBookKeepsPlaceIds() {
        val item = BackedUpBook(book("a.epub"), bookmarks = listOf(bookmark("b1", "a.epub", 1)))

        assertEquals("b1", planPlaceMerge(item, book("a.epub"), null, emptyList(), emptyList()).bookmarks.single().id)
    }

    /** Quy tắc lọc được thêm chứ không ghi đè; mẫu Regex không chạy được bị bỏ. */
    @Test
    fun filtersAreMerged() {
        val current = ContentFilterPreferences(true, listOf(ContentFilterRule(pattern = "Quảng cáo", replacement = "giữ")))
        val backedUp = ContentFilterPreferences(
            false,
            listOf(
                ContentFilterRule(pattern = "quảng cáo", replacement = "mới"),
                ContentFilterRule(pattern = "abc"),
                ContentFilterRule(pattern = "(hỏng", isRegex = true),
                ContentFilterRule(pattern = " ")
            )
        )

        val merged = mergeFilters(current, backedUp)

        assertEquals(listOf("Quảng cáo" to "giữ", "abc" to ""), merged.rules.map { it.pattern to it.replacement })
        assertEquals(true, merged.isFilterEnabled)
        assertEquals(false, mergeFilters(ContentFilterPreferences(), backedUp).isFilterEnabled)
        assertEquals(current, mergeFilters(current, ContentFilterPreferences(true)))

        // Cùng một từ nhưng một bên đổi chữ, một bên chỉ đổi cách đọc: là hai quy tắc khác nhau.
        val speech = ContentFilterRule(pattern = "quảng cáo", replacement = "đọc", isSpeechOnly = true)
        assertEquals(
            listOf(false, true),
            mergeFilters(current, ContentFilterPreferences(true, listOf(speech))).rules.map { it.isSpeechOnly }
        )

        // Regex chỉ khác hoa thường là hai mẫu trái nghĩa.
        val opposite = listOf("\\d+", "\\D+").map { ContentFilterRule(pattern = it, isRegex = true) }
        assertEquals(2, mergeFilters(ContentFilterPreferences(), ContentFilterPreferences(true, opposite)).rules.size)
    }
}

internal fun book(id: String, title: String = "Sách $id", author: String = "Tác giả", chapters: Int = 50) = Book(
    id = id, title = title, author = author, coverPath = null, filePath = "/may-cu/$id",
    addedAt = 10L, lastReadAt = 20L, totalChapters = chapters
)

internal fun progress(bookId: String, chapter: Int, updatedAt: Long) = ReadingProgress(
    bookId = bookId, currentCfi = "epubpro:paragraph:7@0.5", chapterIndex = chapter, pageIndex = 2,
    progressPercentage = 0.25f, totalChapters = 50, updatedAt = updatedAt
)

internal fun bookmark(id: String, bookId: String, chapter: Int) =
    Bookmark(id, bookId, chapter, "Chương $chapter", "epubpro:paragraph:$chapter", 30L)

internal fun highlight(id: String, bookId: String, chapter: Int, note: String?) = Highlight(
    id, bookId, chapter, "epubpro:paragraph:1", "epubpro:paragraph:1", "đoạn tô", "#FFE082", note, 40L
)
