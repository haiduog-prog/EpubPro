package com.epubpro.domain.model

/** Loại cảnh dùng để chọn nhạc nền lúc nghe sách. */
enum class SceneMood {
    CALM,
    TENSE,
    BATTLE,
    SAD
}

/**
 * Bản nhạc người dùng chọn trong máy cho một loại cảnh.
 *
 * @property uri Địa chỉ `content://` của file; chỉ có nghĩa trên máy này.
 * @property name Tên file để hiển thị, `null` khi hệ thống không cho biết tên.
 * @property isUnreadable Lần phát gần nhất không mở được file.
 */
data class SceneTrack(
    val uri: String,
    val name: String? = null,
    val isUnreadable: Boolean = false
)

/**
 * Cài đặt nhạc nền theo cảnh.
 *
 * @property isEnabled Đang bật nhạc nền; mặc định tắt.
 * @property volumePercent Âm lượng nhạc từ 0 đến 100.
 * @property tracks Bản nhạc của các loại cảnh đã chọn; loại không có ở đây thì im lặng.
 */
data class SceneMusicSettings(
    val isEnabled: Boolean = false,
    val volumePercent: Int = DEFAULT_VOLUME_PERCENT,
    val tracks: Map<SceneMood, SceneTrack> = emptyMap()
) {
    companion object {
        const val DEFAULT_VOLUME_PERCENT = 20
    }
}
