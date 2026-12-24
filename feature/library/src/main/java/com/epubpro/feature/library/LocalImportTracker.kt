package com.epubpro.feature.library

import androidx.work.WorkInfo
import java.util.UUID

/**
 * Thay đổi của các tác vụ nhập sách sau một lần WorkManager phát danh sách.
 *
 * @property active Tác vụ đang chờ hoặc đang chạy để hiện trên dialog, `null` nếu không còn tác vụ nào.
 * @property finished Các tác vụ đang theo dõi vừa kết thúc, mỗi tác vụ chỉ được báo một lần.
 */
internal data class LocalImportUpdate(
    val active: WorkInfo?,
    val finished: List<WorkInfo>
)

/**
 * Theo dõi các tác vụ nhập sách theo ID. WorkManager trả danh sách theo tag không theo thứ tự thời gian và còn
 * kèm tác vụ cũ đã xong, nên không thể suy ra cuốn vừa nhập từ vị trí trong danh sách.
 *
 * Chỉ dùng trên một luồng (main thread của ViewModel).
 */
internal class LocalImportTracker {
    private val trackedIds = mutableSetOf<UUID>()
    private var latest: List<WorkInfo> = emptyList()

    /**
     * Bắt đầu theo dõi tác vụ vừa xếp lịch, kể cả khi nó đã chạy xong trước lúc gọi hàm này.
     *
     * @param workId ID tác vụ WorkManager.
     * @return Thay đổi tính trên danh sách gần nhất.
     */
    fun track(workId: UUID): LocalImportUpdate {
        trackedIds += workId
        return evaluate()
    }

    /**
     * Nhận danh sách tác vụ mới từ WorkManager; tác vụ chưa xong được tự động theo dõi.
     *
     * @param workInfos Danh sách tác vụ theo tag, thứ tự bất kỳ.
     * @return Tác vụ đang chạy và các tác vụ vừa kết thúc.
     */
    fun onWorkInfos(workInfos: List<WorkInfo>): LocalImportUpdate {
        latest = workInfos
        return evaluate()
    }

    /** Ngừng theo dõi mọi tác vụ, dùng khi người dùng hủy nhập sách. */
    fun clear() {
        trackedIds.clear()
        latest = emptyList()
    }

    /**
     * So danh sách gần nhất với các ID đang theo dõi.
     *
     * @return Tác vụ đang chạy (ưu tiên RUNNING) và các tác vụ vừa kết thúc.
     */
    private fun evaluate(): LocalImportUpdate {
        val unfinished = latest.filterNot { it.state.isFinished }
        unfinished.mapTo(trackedIds) { it.id }
        return LocalImportUpdate(
            active = unfinished.firstOrNull { it.state == WorkInfo.State.RUNNING } ?: unfinished.firstOrNull(),
            finished = latest.filter { it.state.isFinished && trackedIds.remove(it.id) }
        )
    }
}
