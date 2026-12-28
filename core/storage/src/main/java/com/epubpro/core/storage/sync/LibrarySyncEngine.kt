package com.epubpro.core.storage.sync

import com.epubpro.core.database.dao.LibrarySyncDao
import com.epubpro.core.database.entity.SyncItemEntity
import com.epubpro.core.storage.network.SessionOwner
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
 * Một bản trên máy bị máy chủ từ chối.
 *
 * @property kind Loại dữ liệu.
 * @property itemId Mã mục.
 * @property reason Lý do máy chủ trả về, rỗng khi không rõ.
 * @property valueHash Mã băm của đúng bản bị từ chối; người dùng sửa thành bản khác thì được gửi lại.
 */
internal data class RefusedItem(val kind: String, val itemId: String, val reason: String, val valueHash: String)

/** Nơi nhớ các bản bị từ chối, để không gửi lặp và để báo cho người dùng. */
internal interface RefusedItemStore {
    /**
     * Đọc các bản bị từ chối.
     *
     * @param ownerId Tài khoản.
     * @return Các bản đang nhớ.
     */
    fun refusedOf(ownerId: String): Set<RefusedItem>

    /**
     * Ghi đè các bản bị từ chối.
     *
     * @param ownerId Tài khoản.
     * @param items Các bản cần nhớ.
     */
    fun saveRefused(ownerId: String, items: Set<RefusedItem>)
}

/**
 * Một dòng sổ có từ trước mà không chắc mốc của nó đã từng lên máy chủ.
 *
 * @property kind Loại dữ liệu.
 * @property itemId Mã mục.
 * @property baseHash Mã băm của mốc lúc ghi nhận; mốc đã đổi thì dòng không còn đáng ngờ.
 */
internal data class DoubtfulItem(val kind: String, val itemId: String, val baseHash: String)

/** Nơi nhớ các dòng đáng ngờ, chỉ tìm một lần cho mỗi tài khoản sau khi nâng cấp từ bản cũ. */
internal interface DoubtfulItemStore {
    /**
     * Đọc các dòng đáng ngờ.
     *
     * @param ownerId Tài khoản.
     * @return Các dòng, `null` khi chưa tìm lần nào.
     */
    fun doubtfulOf(ownerId: String): Set<DoubtfulItem>?

    /**
     * Ghi kết quả tìm, kể cả khi không có dòng nào.
     *
     * @param ownerId Tài khoản.
     * @param items Các dòng đáng ngờ.
     */
    fun saveDoubtful(ownerId: String, items: Set<DoubtfulItem>)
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
 * @param refused Nơi nhớ các bản bị máy chủ từ chối.
 * @param doubts Nơi nhớ các dòng cũ không chắc mốc.
 * @param deviceId Mã của máy này.
 * @param deviceName Tên máy hiện cho người dùng ở máy khác.
 * @param isCurrentOwner Cho biết máy còn được đồng bộ dưới tên tài khoản này không; hỏi lại quanh mỗi lần dùng mạng và
 *   trước mỗi lần đưa dữ liệu nhận được vào máy.
 * @param onKindSkipped Báo một loại không đọc hay ghi được trên máy; các loại khác vẫn chạy.
 */
internal class LibrarySyncEngine(
    private val dao: LibrarySyncDao,
    private val api: LibrarySyncApi,
    private val kinds: List<SyncKind>,
    private val cursors: SyncCursorStore,
    private val refused: RefusedItemStore,
    private val doubts: DoubtfulItemStore,
    private val deviceId: String,
    private val deviceName: String,
    private val isCurrentOwner: (ownerId: String) -> Boolean = { true },
    private val onKindSkipped: (kind: String, error: Exception) -> Unit = { _, _ -> }
) {
    /**
     * Đồng bộ hết mọi loại với máy chủ.
     *
     * @param ownerId Tài khoản đang đăng nhập.
     * @return `false` khi máy khác ghi liên tục nên còn mục phải để lần sau gửi.
     * @throws OwnerChangedException Khi máy sang tài khoản khác giữa chừng.
     * @throws Exception Khi không tới được máy chủ. Phần đã xong vẫn được giữ, lần sau làm tiếp.
     */
    suspend fun sync(ownerId: String): Boolean {
        findDoubtful(ownerId)
        pull(ownerId)
        var isAllSent = true
        kinds.forEach { kind ->
            guarded(kind) {
                // Máy khác có thể vừa ghi trong lúc gửi: gộp rồi gửi lại, quá vài lượt thì để lần sau.
                var isKindSent = false
                for (round in 0 until MAX_ROUNDS) {
                    applyIncoming(ownerId, kind)
                    isKindSent = !push(ownerId, kind)
                    if (isKindSent) break
                }
                isAllSent = isAllSent && isKindSent
            }
        }
        return isAllSent
    }

    /**
     * Ghi nhận một lần các dòng có mốc khác bản trên máy chủ, trước khi nhận gì mới.
     *
     * Bản 1.3.1 trở về trước ghi mốc bằng cả bản bị từ chối. Với mục máy chủ từng biết rồi mất (khôi phục bản sao lưu cũ,
     * sau đó đầy chỗ), dòng đó trông y hệt chỗ nghe đang chờ chọn hay dữ liệu máy này ghi khác đi. Không gửi lại các dòng
     * này; chỉ khi có bản mới từ máy khác thì gộp với bản trên máy thay vì ghi đè. Các bản sau không tạo thêm dòng như
     * vậy nên chỉ cần tìm một lần.
     *
     * @param ownerId Tài khoản.
     */
    private suspend fun findDoubtful(ownerId: String) {
        if (doubts.doubtfulOf(ownerId) != null) return
        val rows = kinds.flatMap { dao.items(ownerId, it.name) }
        doubts.saveDoubtful(ownerId, rows.mapNotNullTo(HashSet()) { row ->
            row.localValue?.takeIf { parse(it) != parse(row.remoteValue) }
                ?.let { DoubtfulItem(row.kind, row.itemId, SyncBooks.sha256(it)) }
        })
    }

    /**
     * Đếm các mục đang chờ gửi, không dùng mạng. Bản đã bị từ chối không tính là đang chờ.
     *
     * @param ownerId Tài khoản.
     * @return Số mục theo tên loại, chỉ gồm loại có mục đang chờ.
     */
    suspend fun waitingCounts(ownerId: String): Map<String, Int> = buildMap {
        kinds.forEach { kind ->
            guarded(kind) {
                localChanges(ownerId, kind).count { it.needsSending }.takeIf { it > 0 }?.let { put(kind.name, it) }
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
            val page = overNetwork(ownerId) { api.pull(cursors.cursorOf(ownerId), it) }
            val doubtful = doubts.doubtfulOf(ownerId).orEmpty()
            dao.saveItems(page.items.mapNotNull { received(ownerId, it, doubtful) })
            cursors.saveCursor(ownerId, page.cursor)
        } while (page.hasMore)
    }

    /**
     * Ghi nhận một mục từ máy chủ vào sổ.
     *
     * @param ownerId Tài khoản.
     * @param item Mục nhận được.
     * @param doubtful Các dòng không chắc mốc.
     * @return Dòng cần ghi, `null` khi sổ đã có đúng bản đó.
     */
    private suspend fun received(ownerId: String, item: SyncItemDto, doubtful: Set<DoubtfulItem>): SyncItemEntity? {
        val known = dao.item(ownerId, item.kind, item.itemId)?.withTrueBase()?.withSafeBase(doubtful)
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
        val doubtful = doubts.doubtfulOf(ownerId).orEmpty()
        val rows = dao.items(ownerId, kind.name).map { it.withTrueBase().withSafeBase(doubtful) }
        val local = kind.read()
        val gone = rows.filter { it.isApplied && !local.covers(it.itemId) }
        dao.saveItems(gone.map { it.copy(isApplied = false, localValue = null, sendingValue = null) })

        val taken = mutableListOf<SyncItemEntity>()
        for (row in rows) {
            if (row.isApplied || !local.covers(row.itemId)) continue
            ensureOwner(ownerId)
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
        dao.saveItems(changes.filterNot { it.needsSending || it.isRefused }.map { it.row })
        // Bản từng bị từ chối mà đã được sửa hoặc xóa thì không còn gì để báo.
        val stillRefused = changes.filter { it.isRefused }.mapTo(HashSet()) { it.row.itemId }
        updateRefused(ownerId) { known -> known.filterTo(HashSet()) { it.kind != kind.name || it.itemId in stillRefused } }
        var hasConflict = false
        changes.filter { it.needsSending }.chunked(MAX_CHANGES_PER_PUSH).forEach { batch ->
            // Ghi trước khi gửi: mất trả lời thì lần kéo sau vẫn nhận ra đây là bản của mình.
            ensureOwner(ownerId)
            dao.saveItems(batch.map { it.row.copy(sendingValue = it.value?.toString() ?: JSON_NULL) })
            val body = SyncPushDto(deviceId, deviceName, batch.map { it.toDto() })
            val results = overNetwork(ownerId) { api.push(syncPushBody(body), it) }.results
            check(results.size == batch.size) { "Máy chủ trả ${results.size} kết quả cho ${batch.size} thay đổi" }
            dao.saveItems(batch.zip(results) { change, result -> change.finished(result) })
            val refusedNow = batch.zip(results).filter { (_, result) -> result.isRefused }.map { (change, result) ->
                RefusedItem(kind.name, change.row.itemId, result.reason.orEmpty(), hashOf(change.value))
            }
            if (refusedNow.isNotEmpty()) updateRefused(ownerId) { it + refusedNow }
            hasConflict = hasConflict || results.any { it.status == SyncResultDto.CONFLICT }
        }
        return hasConflict
    }

    /**
     * Sửa danh sách bản bị từ chối, chỉ ghi khi có đổi.
     *
     * @param ownerId Tài khoản.
     * @param change Tính danh sách mới từ danh sách đang có.
     */
    private fun updateRefused(ownerId: String, change: (Set<RefusedItem>) -> Set<RefusedItem>) {
        val before = refused.refusedOf(ownerId)
        val after = change(before)
        if (after != before) refused.saveRefused(ownerId, after)
    }

    /**
     * Tìm các mục trên máy khác với sổ.
     *
     * @param ownerId Tài khoản.
     * @param kind Loại dữ liệu.
     * @return Các thay đổi, gồm cả thay đổi chỉ cần sửa sổ mà không phải gửi.
     */
    private suspend fun localChanges(ownerId: String, kind: SyncKind): List<LocalChange> {
        val rows = dao.items(ownerId, kind.name).associate { it.itemId to it.withTrueBase() }
        val local = kind.read()
        val doubtful = doubts.doubtfulOf(ownerId).orEmpty()
        val refusedHashes = refused.refusedOf(ownerId).filter { it.kind == kind.name }
            .associate { it.itemId to it.valueHash }
        return (local.values.keys + rows.keys).mapNotNull { itemId ->
            val known = rows[itemId]
            // Dòng đáng ngờ mà chưa sửa gì thì không tự gửi; đã sửa thì gửi kèm mốc an toàn, phòng khi phải gộp.
            val row = known?.withSafeBase(doubtful)
            val current = local.values[itemId]
            val remote = parse(row?.remoteValue)
            val value = current?.let { kind.completeForSending(it, remote) }
            when {
                !local.covers(itemId) || row?.isApplied == false -> null
                row == null -> LocalChange(newRow(ownerId, kind, itemId), current, value, needsSending = true)
                current == parse(known.localValue) -> null
                value == remote ->
                    LocalChange(row.settled(localValue = current), current, value, needsSending = false)
                // Mất trên máy mà không phải do người dùng xóa: lần sau lấy lại từ máy chủ.
                value == null && !kind.sendsDeletions ->
                    LocalChange(row.copy(isApplied = false, localValue = null), null, null, needsSending = false)
                refusedHashes[itemId] == hashOf(value) ->
                    LocalChange(row, current, value, needsSending = false, isRefused = true)
                else -> LocalChange(row, current, value, needsSending = true)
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
     * @property current Nội dung trên máy, dùng làm mốc cho lần so sau.
     * @property value Nội dung để gửi, `null` khi đã xóa. Khác [current] khi [SyncKind.completeForSending] thêm phần chỉ
     *   có trên máy chủ.
     * @property needsSending `false` khi không phải gửi: chỉ cần ghi lại [row], hoặc máy chủ đã từ chối đúng bản này.
     * @property isRefused `true` khi máy chủ đã từ chối đúng bản này.
     */
    private class LocalChange(
        val row: SyncItemEntity,
        val current: JsonObject?,
        val value: JsonObject?,
        val needsSending: Boolean,
        val isRefused: Boolean = false
    ) {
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
         * @return Dòng cần ghi. Bản bị từ chối giữ mốc của lần đồng bộ trước: máy khác đổi mục này thì hai bản vẫn
         *   được gộp, thay vì bản trên máy bị coi là chưa đổi rồi bị ghi đè.
         */
        fun finished(result: SyncResultDto): SyncItemEntity {
            val item = result.item
            return when (result.status) {
                SyncResultDto.SAVED -> row.copy(
                    version = item?.version ?: row.version,
                    remoteValue = value?.toString()
                ).settled(current)
                SyncResultDto.CONFLICT -> row.copy(
                    version = item?.version ?: row.version,
                    remoteValue = item?.value?.toString(),
                    deviceName = item?.deviceName.orEmpty(),
                    sendingValue = null,
                    isApplied = false
                )
                else -> row.copy(sendingValue = null)
            }
        }
    }

    /** Lỗi trên đường tới máy chủ, tách khỏi lỗi dữ liệu của từng loại. */
    internal class SyncTransportException(override val cause: Exception) : Exception(cause)

    /** Máy đã sang tài khoản khác hoặc đăng xuất: lượt này bị hủy, không dùng gì thêm từ nó. */
    internal class OwnerChangedException : CancellationException("Tài khoản đồng bộ đã đổi")

    /**
     * Dừng lượt đồng bộ khi máy không còn thuộc tài khoản đã bắt đầu nó.
     *
     * @param ownerId Tài khoản của lượt này.
     * @throws OwnerChangedException Khi tài khoản đã đổi.
     */
    private fun ensureOwner(ownerId: String) {
        if (!isCurrentOwner(ownerId)) throw OwnerChangedException()
    }

    /**
     * Gọi máy chủ dưới tên một tài khoản, đánh dấu lỗi là lỗi đường mạng.
     *
     * @param ownerId Tài khoản của lượt này.
     * @param call Lời gọi API, nhận chủ sở hữu để gắn vào request.
     * @return Kết quả của [call].
     * @throws OwnerChangedException Khi tài khoản đổi trước hoặc trong lúc gọi; kết quả bị bỏ.
     * @throws SyncTransportException Khi gọi không được.
     */
    private suspend fun <T> overNetwork(ownerId: String, call: suspend (SessionOwner) -> T): T {
        ensureOwner(ownerId)
        val result = try {
            call(SessionOwner(ownerId))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            ensureOwner(ownerId)
            throw SyncTransportException(error)
        }
        ensureOwner(ownerId)
        return result
    }

    private companion object {
        /** Giới hạn của máy chủ cho một mục; từ bản đầu tới nay không đổi. */
        const val MAX_VALUE_BYTES = 64 * 1024
        const val MAX_ROUNDS = 3
        const val MAX_CHANGES_PER_PUSH = 50
        const val JSON_NULL = "null"

        /**
         * Sửa mốc của dòng do bản 1.3.1 trở về trước ghi. Các bản đó ghi mốc bằng bản vừa bị máy chủ từ chối, nên bản chỉ
         * có trên máy bị coi là đã gửi và bị máy khác ghi đè.
         *
         * Máy chủ chỉ từ chối hai trường hợp, cả hai đều nhận ra được từ dòng đã lưu: hết chỗ cho mục mới (chưa từng có
         * phiên bản nào mà đã có mốc) và quá dài. Dòng có mốc khác bản trên máy chủ vì lý do khác thì để nguyên: đó là
         * chỗ nghe đang chờ người dùng chọn, hoặc dữ liệu máy này ghi khác đi một chút.
         *
         * @return Dòng với mốc là bản hai bên thật sự từng có chung; `null` khi không còn biết bản đó.
         */
        fun SyncItemEntity.withTrueBase(): SyncItemEntity {
            val base = localValue ?: return this
            val isUnsentNew = version == 0 && remoteValue == null
            // Một ký tự dài nhất 3 byte, nên phần lớn dòng không phải đổi ra byte để đo.
            val isTooLarge = base.length > MAX_VALUE_BYTES / 3 && base.toByteArray().size > MAX_VALUE_BYTES
            return if (isUnsentNew || isTooLarge) copy(localValue = remoteValue.takeIf { isApplied }) else this
        }

        /**
         * Thay mốc của dòng đáng ngờ bằng bản chắc chắn từng có trên máy chủ, để bản trên máy được tính là đã sửa.
         *
         * @param doubtful Các dòng đáng ngờ.
         * @return Dòng với mốc an toàn; giữ nguyên khi không đáng ngờ hoặc mốc đã đổi từ lúc ghi nhận.
         */
        fun SyncItemEntity.withSafeBase(doubtful: Set<DoubtfulItem>): SyncItemEntity {
            val base = localValue ?: return this
            if (doubtful.isEmpty() || DoubtfulItem(kind, itemId, SyncBooks.sha256(base)) !in doubtful) return this
            return copy(localValue = remoteValue.takeIf { isApplied })
        }

        /**
         * Đọc nội dung đã lưu.
         *
         * @param json Chuỗi JSON, `null` hoặc `"null"` là không có.
         * @return Nội dung.
         */
        fun parse(json: String?): JsonObject? = json?.let(JsonParser::parseString) as? JsonObject

        /** `true` khi máy chủ không nhận thay đổi này và gửi lại y nguyên cũng vô ích. */
        val SyncResultDto.isRefused: Boolean
            get() = status != SyncResultDto.SAVED && status != SyncResultDto.CONFLICT

        /**
         * Tính mã băm để nhận ra đúng một bản nội dung.
         *
         * @param value Nội dung, `null` là lệnh xóa.
         * @return Mã băm.
         */
        fun hashOf(value: JsonObject?): String = SyncBooks.sha256(value?.toString() ?: JSON_NULL)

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
