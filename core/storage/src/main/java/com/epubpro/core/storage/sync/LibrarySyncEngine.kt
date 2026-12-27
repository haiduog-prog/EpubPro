package com.epubpro.core.storage.sync

import com.epubpro.core.database.dao.LibrarySyncDao
import com.epubpro.core.database.entity.SyncItemEntity
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException

/** Nơi giữ con trỏ thay đổi của từng tài khoản. */
interface SyncCursorStore {
    /**
     * Đọc con trỏ.
     *
     * @param ownerId Tài khoản.
     * @return Con trỏ của lần kéo trước, `0` khi chưa kéo lần nào.
     */
    fun cursorOf(ownerId: String): Long

    /**
     * Ghi con trỏ sau khi các mục của trang đó đã nằm trong database.
     *
     * @param ownerId Tài khoản.
     * @param cursor Con trỏ mới.
     */
    fun saveCursor(ownerId: String, cursor: Long)
}

/**
 * So dữ liệu trên máy với sổ đồng bộ để biết bên nào đã đổi, rồi kéo, gộp và gửi.
 *
 * Không có hàng đợi thay đổi: dữ liệu hiện tại khác bản ghi trong sổ nghĩa là có việc phải gửi. Nhờ vậy mọi nơi ghi dữ
 * liệu không cần biết tới đồng bộ, và app bị tắt lúc nào cũng không mất thay đổi.
 *
 * @param dao Sổ đồng bộ.
 * @param api API của máy chủ.
 * @param kinds Các loại dữ liệu được đồng bộ.
 * @param cursors Nơi giữ con trỏ.
 * @param deviceId Mã của máy này.
 * @param deviceName Tên máy hiện cho người dùng ở máy khác.
 * @param onKindSkipped Báo một loại không đọc hay ghi được trên máy; các loại khác vẫn chạy.
 */
internal class LibrarySyncEngine(
    private val dao: LibrarySyncDao,
    private val api: LibrarySyncApi,
    private val kinds: List<SyncKind>,
    private val cursors: SyncCursorStore,
    private val deviceId: String,
    private val deviceName: String,
    private val onKindSkipped: (kind: String, error: Exception) -> Unit = { _, _ -> }
) {
    /**
     * Đồng bộ hết mọi loại với máy chủ.
     *
     * @param ownerId Tài khoản đang đăng nhập.
     * @throws Exception Khi không tới được máy chủ. Phần đã xong vẫn được giữ, lần sau làm tiếp.
     */
    suspend fun sync(ownerId: String) {
        pull(ownerId)
        kinds.forEach { kind ->
            guarded(kind) {
                // Máy khác có thể vừa ghi trong lúc gửi: gộp rồi gửi lại, quá vài lượt thì để lần sau.
                for (round in 0 until MAX_ROUNDS) {
                    applyIncoming(ownerId, kind)
                    if (!push(ownerId, kind)) break
                }
            }
        }
    }

    /**
     * Kiểm tra trên máy có gì chưa gửi không, không dùng mạng.
     *
     * @param ownerId Tài khoản.
     * @return `true` khi có thay đổi chưa gửi.
     */
    suspend fun hasLocalChanges(ownerId: String): Boolean = kinds.any { kind ->
        var isChanged = false
        guarded(kind) { isChanged = localChanges(ownerId, kind).any { it.needsSending } }
        isChanged
    }

    /**
     * Chạy phần việc của một loại; lỗi dữ liệu của loại này không chặn các loại khác.
     *
     * @param kind Loại dữ liệu.
     * @param work Phần việc.
     * @throws SyncTransportException Khi lỗi nằm ở đường mạng.
     */
    private suspend fun guarded(kind: SyncKind, work: suspend () -> Unit) {
        try {
            work()
        } catch (error: CancellationException) {
            throw error
        } catch (error: SyncTransportException) {
            throw error
        } catch (error: Exception) {
            onKindSkipped(kind.name, error)
        }
    }

    /**
     * Kéo mọi thay đổi mới về sổ, chưa đụng tới dữ liệu trên máy. Loại chưa biết cũng được giữ, để bản app sau dùng.
     *
     * @param ownerId Tài khoản.
     * @throws SyncTransportException Khi không tới được máy chủ.
     */
    private suspend fun pull(ownerId: String) {
        do {
            val page = overNetwork { api.pull(cursors.cursorOf(ownerId)) }
            dao.saveItems(page.items.mapNotNull { received(ownerId, it) })
            cursors.saveCursor(ownerId, page.cursor)
        } while (page.hasMore)
    }

    /**
     * Ghi nhận một mục từ máy chủ vào sổ.
     *
     * @param ownerId Tài khoản.
     * @param item Mục nhận được.
     * @return Dòng cần ghi, `null` khi sổ đã có đúng bản đó.
     */
    private suspend fun received(ownerId: String, item: SyncItemDto): SyncItemEntity? {
        val known = dao.item(ownerId, item.kind, item.itemId)
        val value = item.value
        if (known != null && known.version == item.version && parse(known.remoteValue) == value) return null
        // Lần gửi trước của chính máy này đã tới nơi mà không nhận được trả lời.
        val isOurs = known?.sendingValue != null && parse(known.sendingValue) == value
        return SyncItemEntity(
            ownerId = ownerId,
            kind = item.kind,
            itemId = item.itemId,
            version = item.version,
            remoteValue = value?.toString(),
            localValue = if (isOurs) value?.toString() else known?.localValue,
            isApplied = isOurs,
            deviceName = item.deviceName.orEmpty()
        )
    }

    /**
     * Đưa các mục đã nhận vào dữ liệu trên máy, gộp khi máy này cũng đã đổi.
     *
     * @param ownerId Tài khoản.
     * @param kind Loại dữ liệu.
     */
    private suspend fun applyIncoming(ownerId: String, kind: SyncKind) {
        val rows = dao.items(ownerId, kind.name)
        val local = kind.read()
        val gone = rows.filter { it.isApplied && !local.covers(it.itemId) }
        dao.saveItems(gone.map { it.copy(isApplied = false, localValue = null, sendingValue = null) })

        val taken = mutableListOf<SyncItemEntity>()
        for (row in rows) {
            if (row.isApplied || !local.covers(row.itemId)) continue
            val remote = parse(row.remoteValue)
            val current = local.values[row.itemId]
            val base = parse(row.localValue)
            val outcome = when {
                current == remote -> MergeResult.TakeRemote
                current == base -> MergeResult.TakeRemote
                else -> kind.merge(row.itemId, base, current, remote, row.deviceName)
            }
            when (outcome) {
                MergeResult.TakeRemote -> {
                    if (current == remote || kind.apply(row.itemId, remote, row.deviceName)) {
                        taken += row
                    } else {
                        dao.saveItems(listOf(row.settled(localValue = current)))
                    }
                }
                is MergeResult.Merged -> {
                    if (current == outcome.value || kind.apply(row.itemId, outcome.value, row.deviceName)) {
                        // Ghi bản của máy khác làm mốc, để phần đã gộp thêm được gửi đi ở bước sau.
                        dao.saveItems(listOf(row.settled(localValue = remote)))
                    } else {
                        dao.saveItems(listOf(row.settled(localValue = current)))
                    }
                }
                MergeResult.KeepLocal -> dao.saveItems(listOf(row.settled(localValue = remote)))
                MergeResult.WaitForUser -> dao.saveItems(listOf(row.settled(localValue = current)))
            }
        }
        if (taken.isEmpty()) return
        // Đọc lại thay vì ghi luôn bản nhận được: cùng một chỗ nghe có thể được máy này viết khác đi (số chương, số đoạn).
        val after = kind.read()
        dao.saveItems(taken.map { it.settled(localValue = after.values[it.itemId]) })
    }

    /**
     * Gửi các thay đổi trên máy.
     *
     * @param ownerId Tài khoản.
     * @param kind Loại dữ liệu.
     * @return `true` khi có mục bị máy khác đổi trước, cần gộp rồi gửi lại.
     * @throws SyncTransportException Khi không tới được máy chủ.
     */
    private suspend fun push(ownerId: String, kind: SyncKind): Boolean {
        val changes = localChanges(ownerId, kind)
        dao.saveItems(changes.filterNot { it.needsSending }.map { it.row })
        var hasConflict = false
        changes.filter { it.needsSending }.chunked(MAX_CHANGES_PER_PUSH).forEach { batch ->
            // Ghi trước khi gửi: mất trả lời thì lần kéo sau vẫn nhận ra đây là bản của mình.
            dao.saveItems(batch.map { it.row.copy(sendingValue = it.value?.toString() ?: JSON_NULL) })
            val body = SyncPushDto(deviceId, deviceName, batch.map { it.toDto() })
            val results = overNetwork { api.push(syncPushBody(body)) }.results
            check(results.size == batch.size) { "Máy chủ trả ${results.size} kết quả cho ${batch.size} thay đổi" }
            dao.saveItems(batch.zip(results) { change, result -> change.finished(result) })
            hasConflict = hasConflict || results.any { it.status == SyncResultDto.CONFLICT }
        }
        return hasConflict
    }

    /**
     * Tìm các mục trên máy khác với sổ.
     *
     * @param ownerId Tài khoản.
     * @param kind Loại dữ liệu.
     * @return Các thay đổi, gồm cả thay đổi chỉ cần sửa sổ mà không phải gửi.
     */
    private suspend fun localChanges(ownerId: String, kind: SyncKind): List<LocalChange> {
        val rows = dao.items(ownerId, kind.name).associateBy { it.itemId }
        val local = kind.read()
        return (local.values.keys + rows.keys).mapNotNull { itemId ->
            val row = rows[itemId]
            val value = local.values[itemId]
            when {
                !local.covers(itemId) || row?.isApplied == false -> null
                row == null -> LocalChange(newRow(ownerId, kind, itemId), value, needsSending = true)
                value == parse(row.localValue) -> null
                value == parse(row.remoteValue) ->
                    LocalChange(row.settled(localValue = value), value, needsSending = false)
                // Mất trên máy mà không phải do người dùng xóa: lần sau lấy lại từ máy chủ.
                value == null && !kind.sendsDeletions ->
                    LocalChange(row.copy(isApplied = false, localValue = null), value = null, needsSending = false)
                else -> LocalChange(row, value, needsSending = true)
            }
        }
    }

    /**
     * Dòng cho mục chưa có trên máy chủ.
     *
     * @param ownerId Tài khoản.
     * @param kind Loại dữ liệu.
     * @param itemId Mã mục.
     * @return Dòng ở phiên bản 0.
     */
    private fun newRow(ownerId: String, kind: SyncKind, itemId: String) = SyncItemEntity(
        ownerId = ownerId,
        kind = kind.name,
        itemId = itemId,
        version = 0,
        remoteValue = null,
        isApplied = true
    )

    /**
     * Một mục trên máy khác với sổ.
     *
     * @property row Dòng trong sổ.
     * @property value Nội dung trên máy, `null` khi đã xóa.
     * @property needsSending `false` khi chỉ cần ghi lại [row].
     */
    private class LocalChange(val row: SyncItemEntity, val value: JsonObject?, val needsSending: Boolean) {
        /**
         * Đổi sang dạng gửi đi.
         *
         * @return Thay đổi kèm phiên bản máy đã thấy.
         */
        fun toDto() = SyncChangeDto(row.kind, row.itemId, row.version, value)

        /**
         * Tính dòng sổ sau khi máy chủ trả lời.
         *
         * @param result Kết quả của thay đổi này.
         * @return Dòng cần ghi. Bản bị từ chối coi như đã xong để không gửi mãi; sửa tiếp thì mới gửi lại.
         */
        fun finished(result: SyncResultDto): SyncItemEntity {
            val item = result.item
            return when (result.status) {
                SyncResultDto.SAVED -> row.copy(
                    version = item?.version ?: row.version,
                    remoteValue = value?.toString()
                ).settled(value)
                SyncResultDto.CONFLICT -> row.copy(
                    version = item?.version ?: row.version,
                    remoteValue = item?.value?.toString(),
                    deviceName = item?.deviceName.orEmpty(),
                    sendingValue = null,
                    isApplied = false
                )
                else -> row.settled(value)
            }
        }
    }

    /** Lỗi trên đường tới máy chủ, tách khỏi lỗi dữ liệu của từng loại. */
    internal class SyncTransportException(override val cause: Exception) : Exception(cause)

    private companion object {
        const val MAX_ROUNDS = 3
        const val MAX_CHANGES_PER_PUSH = 50
        const val JSON_NULL = "null"

        /**
         * Gọi máy chủ, đánh dấu lỗi là lỗi đường mạng.
         *
         * @param call Lời gọi API.
         * @return Kết quả của [call].
         * @throws SyncTransportException Khi gọi không được.
         */
        suspend fun <T> overNetwork(call: suspend () -> T): T = try {
            call()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            throw SyncTransportException(error)
        }

        /**
         * Đọc nội dung đã lưu.
         *
         * @param json Chuỗi JSON, `null` hoặc `"null"` là không có.
         * @return Nội dung.
         */
        fun parse(json: String?): JsonObject? = json?.let(JsonParser::parseString) as? JsonObject

        /**
         * Đánh dấu một dòng đã khớp giữa máy và máy chủ.
         *
         * @param localValue Nội dung trên máy dùng làm mốc cho lần so sau.
         * @return Dòng cần ghi.
         */
        fun SyncItemEntity.settled(localValue: JsonObject?) =
            copy(localValue = localValue?.toString(), sendingValue = null, isApplied = true)
    }
}
