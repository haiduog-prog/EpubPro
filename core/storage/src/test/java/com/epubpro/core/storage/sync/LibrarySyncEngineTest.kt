package com.epubpro.core.storage.sync

import com.epubpro.core.database.dao.LibrarySyncDao
import com.epubpro.core.database.entity.ListeningOfferEntity
import com.epubpro.core.database.entity.SyncBookKeyEntity
import com.epubpro.core.database.entity.SyncItemEntity
import com.epubpro.core.storage.InMemoryPreferences
import com.epubpro.core.storage.network.SessionOwner
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.RequestBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Chạy hai máy ảo cùng một máy chủ giả để kiểm tra cách so, gộp và gửi. */
class LibrarySyncEngineTest {
    private val server = FakeServer()
    private val s25 = Phone("s25", server)
    private val ultra = Phone("ultra", server)

    @Test
    fun `a change on one phone reaches the other and nothing is sent twice`() = runTest {
        s25.kind.values["sach"] = json("""{"toc":1}""")
        s25.sync()
        ultra.sync()

        assertEquals(json("""{"toc":1}"""), ultra.kind.values["sach"])
        val sent = server.pushCount
        s25.sync()
        ultra.sync()
        assertEquals("Không có gì đổi thì không gửi", sent, server.pushCount)
        assertFalse(ultra.hasLocalChanges())
    }

    @Test
    fun `different fields changed on both phones are both kept`() = runTest {
        s25.kind.values["sach"] = json("""{"toc":1,"giong":"a"}""")
        s25.sync(); ultra.sync()

        s25.kind.values["sach"] = json("""{"toc":2,"giong":"a"}""")
        ultra.kind.values["sach"] = json("""{"toc":1,"giong":"b"}""")
        s25.sync(); ultra.sync(); s25.sync()

        val both = json("""{"toc":2,"giong":"b"}""")
        assertEquals(both, s25.kind.values["sach"])
        assertEquals(both, ultra.kind.values["sach"])
        assertEquals(both, server.valueOf("sach"))
    }

    @Test
    fun `a write racing with this phone is merged and sent again`() = runTest {
        s25.kind.values["sach"] = json("""{"toc":1,"giong":"a"}""")
        s25.sync(); ultra.sync()

        ultra.kind.values["sach"] = json("""{"toc":1,"giong":"b"}""")
        s25.kind.values["sach"] = json("""{"toc":2,"giong":"a"}""")
        // Máy kia ghi đúng giữa lúc máy này đã kéo xong và sắp gửi.
        s25.api.beforePush = { ultra.sync() }
        s25.sync()

        assertEquals(json("""{"toc":2,"giong":"b"}"""), server.valueOf("sach"))
        assertEquals(json("""{"toc":2,"giong":"b"}"""), s25.kind.values["sach"])
    }

    @Test
    fun `a lost reply does not turn into a conflict with itself`() = runTest {
        s25.kind.merger = { MergeResult.WaitForUser }
        s25.kind.values["sach"] = json("""{"toc":1}""")
        s25.api.losesReply = true
        try {
            s25.sync()
            error("Phải báo lỗi mạng")
        } catch (_: LibrarySyncEngine.SyncTransportException) {
        }
        s25.kind.values["sach"] = json("""{"toc":2}""")
        s25.sync()

        assertEquals(json("""{"toc":2}"""), server.valueOf("sach"))
        assertEquals(0, s25.kind.mergeCount)
    }

    @Test
    fun `clearing on one phone clears the other`() = runTest {
        s25.kind.values["sach"] = json("""{"toc":1}""")
        s25.sync(); ultra.sync()
        s25.kind.values.remove("sach")
        s25.sync(); ultra.sync()

        assertNull(ultra.kind.values["sach"])
        assertNull(server.valueOf("sach"))
    }

    @Test
    fun `a book removed from the shelf is neither cleared elsewhere nor forgotten`() = runTest {
        s25.kind.values["sach"] = json("""{"toc":1}""")
        s25.sync(); ultra.sync()
        s25.kind.values.remove("sach")
        s25.kind.missing += "sach"
        s25.sync()
        assertEquals(json("""{"toc":1}"""), server.valueOf("sach"))

        ultra.kind.values["sach"] = json("""{"toc":5}""")
        ultra.sync(); s25.sync()
        assertNull("Chưa có sách thì chưa áp dụng", s25.kind.values["sach"])
        s25.kind.missing.clear()
        s25.sync()
        assertEquals("Thêm lại sách thì nhận bản mới nhất", json("""{"toc":5}"""), s25.kind.values["sach"])
    }

    @Test
    fun `data that vanished without the user is fetched back instead of deleted`() = runTest {
        s25.kind.sendsDeletions = false
        s25.kind.values["sach"] = json("""{"toc":1}""")
        s25.sync()
        s25.kind.values.remove("sach")
        s25.sync(); s25.sync()

        assertEquals(json("""{"toc":1}"""), server.valueOf("sach"))
        assertEquals(json("""{"toc":1}"""), s25.kind.values["sach"])
    }

    @Test
    fun `a value waiting for the user stays put until this phone changes it`() = runTest {
        s25.kind.values["sach"] = json("""{"cho":1}""")
        s25.sync(); ultra.sync()
        s25.kind.merger = { MergeResult.WaitForUser }
        ultra.kind.values["sach"] = json("""{"cho":9}""")
        ultra.sync()
        s25.kind.values["sach"] = json("""{"cho":2}""")
        s25.sync(); s25.sync()

        assertEquals("Chưa đè chỗ của máy kia", json("""{"cho":9}"""), server.valueOf("sach"))
        assertEquals("Chưa dời chỗ của máy này", json("""{"cho":2}"""), s25.kind.values["sach"])
        s25.kind.values["sach"] = json("""{"cho":3}""")
        s25.sync()
        assertEquals("Nghe tiếp trên máy này là đã chọn máy này", json("""{"cho":3}"""), server.valueOf("sach"))
    }

    @Test
    fun `a value that cannot be applied now is not sent back over the other phone`() = runTest {
        s25.kind.values["sach"] = json("""{"cho":1}""")
        s25.sync(); ultra.sync()
        ultra.kind.values["sach"] = json("""{"cho":9}""")
        ultra.sync()
        s25.kind.canApply = false
        s25.sync(); s25.sync()

        assertEquals(json("""{"cho":9}"""), server.valueOf("sach"))
        assertEquals(json("""{"cho":1}"""), s25.kind.values["sach"])
    }

    @Test
    fun `a rejected value is not sent forever`() = runTest {
        server.rejects = true
        s25.kind.values["sach"] = json("""{"toc":1}""")
        s25.sync(); s25.sync()

        assertEquals(1, server.pushCount)
        assertFalse(s25.hasLocalChanges())
        assertEquals(listOf("sach" to "too_large"), s25.refused.map { it.itemId to it.reason })
    }

    @Test
    fun `only the refused item stays behind and it is sent again once edited`() = runTest {
        s25.kind.values["sach"] = json("""{"toc":1}""")
        s25.kind.values["dai"] = json("""{"toc":1}""")
        server.rejectedIds += "dai"
        assertTrue(s25.sync()); ultra.sync()
        assertEquals(json("""{"toc":1}"""), ultra.kind.values["sach"])
        assertNull(ultra.kind.values["dai"])
        assertTrue("Bản bị từ chối không phải đang chờ", s25.engine.waitingCounts(OWNER).isEmpty())

        server.rejectedIds.clear()
        s25.kind.values["dai"] = json("""{"toc":2}""")
        assertEquals(mapOf("thu" to 1), s25.engine.waitingCounts(OWNER))
        s25.sync(); ultra.sync()
        assertEquals(json("""{"toc":2}"""), ultra.kind.values["dai"])
        assertTrue(s25.refused.isEmpty())
    }

    @Test
    fun `a refused edit is not overwritten when the other phone changes the item`() = runTest {
        s25.kind.values["sach"] = json("""{"toc":1,"giong":"a"}""")
        s25.sync(); ultra.sync()
        server.rejectedIds += "sach"
        s25.kind.values["sach"] = json("""{"toc":1,"giong":"rat dai"}""")
        s25.sync()

        server.rejectedIds.clear()
        ultra.kind.values["sach"] = json("""{"toc":2,"giong":"a"}""")
        ultra.sync(); s25.sync()

        assertEquals(json("""{"toc":2,"giong":"rat dai"}"""), s25.kind.values["sach"])
        assertTrue(s25.refused.isEmpty())
    }

    @Test
    fun `a refused item removed on this phone is no longer reported`() = runTest {
        server.rejects = true
        s25.kind.values["sach"] = json("""{"toc":1}""")
        s25.sync()
        s25.kind.values.remove("sach")
        s25.sync()

        assertTrue(s25.refused.isEmpty())
    }

    @Test
    fun `names refused before 1_4_0 are merged instead of overwritten after the update`() = runTest {
        val shared = json("""{"names":{"a":"A"}}""")
        s25.kind.values["sach"] = shared
        s25.sync(); ultra.sync()
        // Bản 1.3.1 gửi bảng quá dài, bị từ chối nhưng vẫn ghi vào sổ là đã khớp.
        val long = "x".repeat(70_000)
        val local = json("""{"names":{"a":"A","b":"$long"}}""")
        s25.kind.values["sach"] = local
        s25.dao.saveItems(s25.dao.items(OWNER, "thu").map { it.copy(localValue = local.toString()) })

        ultra.kind.values["sach"] = json("""{"names":{"a":"A","c":"C"}}""")
        ultra.sync(); s25.sync()

        assertEquals(json("""{"names":{"a":"A","c":"C","b":"$long"}}"""), s25.kind.values["sach"])
    }

    @Test
    fun `a new item refused before 1_4_0 is sent again after the update`() = runTest {
        s25.kind.values["sach"] = json("""{"toc":1}""")
        s25.dao.saveItems(
            listOf(
                SyncItemEntity(OWNER, "thu", "sach", 0, null, localValue = """{"toc":1}""", isApplied = true)
            )
        )
        assertTrue(s25.hasLocalChanges())
        s25.sync(); ultra.sync()
        assertEquals(json("""{"toc":1}"""), ultra.kind.values["sach"])
    }

    @Test
    fun `a new item refused before 1_4_0 is merged with the one another phone made`() = runTest {
        s25.kind.values["sach"] = json("""{"names":{"a":"A"}}""")
        s25.dao.saveItems(
            listOf(
                SyncItemEntity(OWNER, "thu", "sach", 0, null, localValue = """{"names":{"a":"A"}}""", isApplied = true)
            )
        )
        ultra.kind.values["sach"] = json("""{"names":{"b":"B"}}""")
        ultra.sync(); s25.sync(); ultra.sync()

        val both = json("""{"names":{"a":"A","b":"B"}}""")
        assertEquals(both, s25.kind.values["sach"])
        assertEquals(both, ultra.kind.values["sach"])
    }

    /** Máy chủ khôi phục bản cũ làm mất mục rồi đầy chỗ: bản 1.3.1 đã biết phiên bản 1 vẫn bị từ chối `too_many`. */
    private suspend fun refuseKnownItemLike131(shared: JsonObject, edited: JsonObject) {
        s25.kind.values["sach"] = shared
        ultra.kind.values["sach"] = shared
        val row = SyncItemEntity(OWNER, "thu", "sach", 1, shared.toString(), shared.toString(), isApplied = true)
        ultra.dao.saveItems(listOf(row))
        s25.kind.values["sach"] = edited
        s25.dao.saveItems(listOf(row.copy(localValue = edited.toString())))
    }

    @Test
    fun `a known item refused before 1_4_0 is merged when another phone sends a new copy`() = runTest {
        refuseKnownItemLike131(json("""{"toc":1,"giong":"a"}"""), json("""{"toc":1,"giong":"b"}"""))
        s25.sync()
        assertEquals("Chưa rõ thì không tự gửi", 0, server.pushCount)

        server.restore(SyncItemDto("thu", "sach", json("""{"toc":2,"giong":"a"}"""), 2, "ultra"))
        s25.sync()

        val both = json("""{"toc":2,"giong":"b"}""")
        assertEquals(both, s25.kind.values["sach"])
        assertEquals(both, server.valueOf("sach"))
    }

    @Test
    fun `an edit on top of a refused one keeps both when the server answers with a conflict`() = runTest {
        refuseKnownItemLike131(json("""{"toc":1,"giong":"a","nen":0}"""), json("""{"toc":1,"giong":"b","nen":0}"""))
        s25.sync()
        s25.kind.values["sach"] = json("""{"toc":1,"giong":"b","nen":5}""")
        s25.api.beforePush = {
            server.restore(SyncItemDto("thu", "sach", json("""{"toc":2,"giong":"a","nen":0}"""), 2, "ultra"))
        }
        s25.sync()

        assertEquals(json("""{"toc":2,"giong":"b","nen":5}"""), s25.kind.values["sach"])
        assertEquals(json("""{"toc":2,"giong":"b","nen":5}"""), server.valueOf("sach"))
    }

    @Test
    fun `rows that differ for normal reasons after the update still take the other phone's copy`() = runTest {
        s25.sync()
        assertEquals("Chỉ tìm một lần", emptySet<DoubtfulItem>(), s25.doubts.doubtfulOf(OWNER))
        refuseKnownItemLike131(json("""{"toc":1}"""), json("""{"toc":1.5}"""))
        server.restore(SyncItemDto("thu", "sach", json("""{"toc":2}"""), 2, "ultra"))
        s25.sync()

        assertEquals(json("""{"toc":2}"""), s25.kind.values["sach"])
        assertEquals(0, s25.kind.mergeCount)
        assertEquals(0, server.pushCount)
    }

    @Test
    fun `nothing is sent once the phone moves to another account after the pull`() = runTest {
        s25.kind.values["sach"] = json("""{"toc":1}""")
        s25.api.afterPull = { s25.currentOwner = "nguoi-khac" }

        assertThrows(LibrarySyncEngine.OwnerChangedException::class.java) { runBlocking { s25.sync() } }
        assertEquals(0, server.pushCount)
    }

    @Test
    fun `values received for the old account are not applied after the switch`() = runTest {
        ultra.kind.values["sach"] = json("""{"toc":9}""")
        ultra.sync()
        s25.api.afterPull = { s25.currentOwner = null }

        assertThrows(LibrarySyncEngine.OwnerChangedException::class.java) { runBlocking { s25.sync() } }
        assertNull(s25.kind.values["sach"])
        assertTrue(s25.dao.items(OWNER, "thu").isEmpty())

        s25.currentOwner = OWNER
        s25.sync()
        assertEquals("Về lại tài khoản cũ thì nhận đủ", json("""{"toc":9}"""), s25.kind.values["sach"])
    }

    @Test
    fun `a push answered after the switch is not a conflict with itself later`() = runTest {
        s25.kind.values["sach"] = json("""{"toc":1}""")
        s25.api.beforePush = { s25.currentOwner = null }
        assertThrows(LibrarySyncEngine.OwnerChangedException::class.java) { runBlocking { s25.sync() } }

        s25.currentOwner = OWNER
        s25.sync()
        assertEquals(0, s25.kind.mergeCount)
        assertFalse(s25.hasLocalChanges())
        assertEquals(setOf(OWNER), s25.api.owners)
    }

    @Test
    fun `a running request is cancelled as soon as the account changes`() = runTest {
        val owner = MutableStateFlow<String?>(OWNER)
        val started = CompletableDeferred<Unit>()
        var error: Throwable? = null
        val job = launch {
            error = runCatching {
                whileOwner(OWNER, owner) {
                    started.complete(Unit)
                    awaitCancellation()
                }
            }.exceptionOrNull()
        }
        started.await()
        owner.value = "nguoi-khac"
        job.join()
        assertTrue("$error", error is LibrarySyncEngine.OwnerChangedException)
        assertEquals("Không đổi tài khoản thì chạy trọn", 7, whileOwner("nguoi-khac", owner) { 7 })
    }

    @Test
    fun `an unreadable kind sends nothing and does not stop the sync`() = runTest {
        s25.kind.values["sach"] = json("""{"toc":1}""")
        s25.sync()
        s25.kind.isUnreadable = true
        s25.kind.values.clear()
        s25.sync()

        assertEquals(json("""{"toc":1}"""), server.valueOf("sach"))
        assertEquals(listOf("thu"), s25.skipped)
    }

    @Test
    fun `two accounts on one phone keep separate records`() = runTest {
        s25.kind.values["sach"] = json("""{"toc":1}""")
        s25.sync()
        assertTrue(s25.engine.hasLocalChanges("nguoi-khac"))
        assertFalse(s25.engine.hasLocalChanges(OWNER))
    }

    @Test
    fun `a deleted item in the server reply is read as no value`() {
        val page = Gson().fromJson(
            """{"items":[{"kind":"thu","item_id":"sach","value":null,"version":2,"device_name":"Ultra"},
                {"kind":"thu","item_id":"khac","value":{"toc":1},"version":1}],"cursor":7,"has_more":true}""",
            SyncPageDto::class.java
        )
        assertEquals(listOf(null, json("""{"toc":1}""")), page.items.map { it.value })
        assertEquals(7L to true, page.cursor to page.hasMore)
    }

    /** Một máy: dữ liệu, sổ và bộ máy đồng bộ riêng. */
    private class Phone(name: String, server: FakeServer) {
        val kind = FakeKind()
        val api = FakeApi(name, server)
        val skipped = mutableListOf<String>()
        var refused = emptySet<RefusedItem>()
        var currentOwner: String? = OWNER
        val dao = FakeDao()
        val doubts = DoubtfulItemPreferences(InMemoryPreferences())
        val engine = LibrarySyncEngine(
            dao = dao,
            api = api,
            kinds = listOf(kind),
            cursors = object : SyncCursorStore {
                private val saved = mutableMapOf<String, Long>()
                override fun cursorOf(ownerId: String): Long = saved[ownerId] ?: 0L
                override fun saveCursor(ownerId: String, cursor: Long) {
                    saved[ownerId] = cursor
                }
            },
            refused = object : RefusedItemStore {
                private val saved = mutableMapOf<String, Set<RefusedItem>>()
                override fun refusedOf(ownerId: String): Set<RefusedItem> = saved[ownerId].orEmpty()
                override fun saveRefused(ownerId: String, items: Set<RefusedItem>) {
                    saved[ownerId] = items
                    refused = items
                }
            },
            doubts = doubts,
            deviceId = name,
            deviceName = name,
            isCurrentOwner = { it == currentOwner },
            onKindSkipped = { kind, _ -> skipped += kind }
        )

        /** Đồng bộ một lượt; trả về `true` khi đã gửi hết. */
        suspend fun sync() = engine.sync(OWNER)

        /** @return `true` khi máy có thay đổi chưa gửi. */
        suspend fun hasLocalChanges(): Boolean = engine.hasLocalChanges(OWNER)
    }

    /** Dữ liệu trên máy chỉ là một bảng trong bộ nhớ. */
    private class FakeKind : SyncKind {
        override val name = "thu"
        override var sendsDeletions = true
        val values = mutableMapOf<String, JsonObject>()
        val missing = mutableSetOf<String>()
        var canApply = true
        var isUnreadable = false
        var mergeCount = 0
        var merger: ((JsonObject?) -> MergeResult)? = null

        override suspend fun read(): LocalItems {
            if (isUnreadable) throw IOException("hỏng")
            return LocalItems(values.filterKeys { it !in missing }) { it !in missing }
        }

        override suspend fun apply(itemId: String, value: JsonObject?, deviceName: String): Boolean {
            if (canApply) if (value == null) values.remove(itemId) else values[itemId] = value
            return canApply
        }

        override suspend fun merge(
            itemId: String,
            base: JsonObject?,
            local: JsonObject?,
            remote: JsonObject?,
            deviceName: String
        ): MergeResult {
            mergeCount++
            return merger?.invoke(remote) ?: mergeByField(base, local, remote)
        }
    }

    /** Máy chủ giả, cùng luật phiên bản với API thật. */
    internal class FakeServer {
        private val items = LinkedHashMap<String, Pair<Long, SyncItemDto>>()
        private var clock = 0L
        var pushCount = 0
        var rejects = false
        val rejectedIds = mutableSetOf<String>()

        /** Nội dung đang lưu theo mã mục. */
        val values: Map<String, JsonObject?> get() = items.mapValues { it.value.second.value }

        /**
         * Lấy các mục đổi sau con trỏ.
         *
         * @param after Con trỏ.
         * @return Trang thay đổi.
         */
        fun page(after: Long) = SyncPageDto(
            items = items.values.filter { it.first > after }.sortedBy { it.first }.map { it.second },
            cursor = clock,
            hasMore = false
        )

        /**
         * Ghi một thay đổi.
         *
         * @param device Máy gửi.
         * @param change Thay đổi dạng JSON.
         * @return Kết quả.
         */
        fun save(device: String, change: JsonObject): SyncResultDto {
            val id = change["item_id"].asString
            if (rejects || id in rejectedIds) return SyncResultDto("rejected", null, "too_large")
            val known = items[id]?.second
            if (change["base_version"].asInt != (known?.version ?: 0)) return SyncResultDto(SyncResultDto.CONFLICT, known)
            check(change.has("value")) { "Thiếu value" }
            val saved = SyncItemDto(
                change["kind"].asString, id, change["value"] as? JsonObject, (known?.version ?: 0) + 1, device
            )
            items[id] = ++clock to saved
            return SyncResultDto(SyncResultDto.SAVED, saved)
        }

        /**
         * Đặt thẳng một mục, như khi máy khác đã gửi nó lên sau lần máy chủ khôi phục.
         *
         * @param item Mục cần đặt.
         */
        fun restore(item: SyncItemDto) {
            items[item.itemId] = ++clock to item
        }

        /**
         * Xem nội dung đang lưu.
         *
         * @param id Mã mục.
         * @return Nội dung, `null` khi không có hoặc đã xóa.
         */
        fun valueOf(id: String): JsonObject? = items[id]?.second?.value
    }

    /** Đường mạng của một máy tới máy chủ giả. */
    internal class FakeApi(private val device: String, private val server: FakeServer) : LibrarySyncApi {
        var beforePush: (suspend () -> Unit)? = null
        var afterPull: (() -> Unit)? = null
        var losesReply = false
        val owners = mutableSetOf<String>()

        override suspend fun pull(after: Long, owner: SessionOwner): SyncPageDto = server.page(after).also {
            owners += owner.userId
            afterPull?.invoke()
            afterPull = null
        }

        override suspend fun push(body: RequestBody, owner: SessionOwner): SyncPushResultDto {
            owners += owner.userId
            beforePush?.let {
                beforePush = null
                it()
            }
            server.pushCount++
            val sent = JsonParser.parseString(Buffer().also(body::writeTo).readUtf8()).asJsonObject
            val results = sent["changes"].asJsonArray.map { server.save(device, it.asJsonObject) }
            if (losesReply) {
                losesReply = false
                throw IOException("mất mạng")
            }
            return SyncPushResultDto(results)
        }
    }

    /** Sổ đồng bộ trong bộ nhớ. */
    internal class FakeDao : LibrarySyncDao {
        private val rows = mutableMapOf<Triple<String, String, String>, SyncItemEntity>()

        override suspend fun items(ownerId: String, kind: String): List<SyncItemEntity> =
            rows.values.filter { it.ownerId == ownerId && it.kind == kind }

        override suspend fun item(ownerId: String, kind: String, itemId: String): SyncItemEntity? =
            rows[Triple(ownerId, kind, itemId)]

        override suspend fun saveItems(items: List<SyncItemEntity>) =
            items.forEach { rows[Triple(it.ownerId, it.kind, it.itemId)] = it }

        override suspend fun bookKeys(): List<SyncBookKeyEntity> = emptyList()
        override suspend fun saveBookKeys(keys: List<SyncBookKeyEntity>) = Unit
        override fun observeItems(ownerId: String, kind: String): Flow<List<SyncItemEntity>> = flowOf(emptyList())

        override fun observeOffer(bookId: String): Flow<ListeningOfferEntity?> = flowOf(null)
        override suspend fun saveOffers(offers: List<ListeningOfferEntity>) = Unit
        override suspend fun deleteOffers(bookIds: List<String>) = Unit
    }

    private companion object {
        const val OWNER = "toi"

        /**
         * Đọc JSON trong test.
         *
         * @param text Chuỗi JSON.
         * @return Nội dung.
         */
        fun json(text: String): JsonObject = JsonParser.parseString(text).asJsonObject
    }
}
