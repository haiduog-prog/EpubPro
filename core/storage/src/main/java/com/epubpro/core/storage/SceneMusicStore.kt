package com.epubpro.core.storage

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.edit
import com.epubpro.domain.model.SceneMood
import com.epubpro.domain.model.SceneMusicSettings
import com.epubpro.domain.model.SceneTrack
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** Quyền đọc file nhạc người dùng đã chọn; tách riêng để kiểm thử không cần `ContentResolver`. */
interface SceneTrackAccess {
    /**
     * Giữ quyền đọc file qua các lần mở app.
     *
     * @param uri Địa chỉ file.
     */
    fun keep(uri: String)

    /**
     * Trả quyền đọc đã giữ.
     *
     * @param uri Địa chỉ file.
     */
    fun release(uri: String)

    /**
     * Lấy tên file để hiển thị.
     *
     * @param uri Địa chỉ file.
     * @return Tên file, hoặc `null` khi không đọc được.
     */
    fun nameOf(uri: String): String?
}

/**
 * [SceneTrackAccess] dùng `ContentResolver`. Mọi lỗi được bỏ qua: không giữ được quyền thì lần phát sau báo không
 * mở được file. Không ghi log địa chỉ hay tên file.
 *
 * @param context Context của ứng dụng.
 */
private class ContentTrackAccess(private val context: Context) : SceneTrackAccess {
    override fun keep(uri: String) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    override fun release(uri: String) {
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                Uri.parse(uri),
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    override fun nameOf(uri: String): String? = runCatching {
        context.contentResolver.query(Uri.parse(uri), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()
}

/**
 * Lưu cài đặt nhạc nền theo cảnh. Địa chỉ file chỉ có nghĩa trên máy này nên file cài đặt riêng này bị loại khỏi
 * sao lưu của Android và không nằm trong bản sao lưu thư viện.
 *
 * @param context Context của ứng dụng.
 * @param access Quyền đọc các file đã chọn.
 * @param ioDispatcher Luồng đọc tên file.
 */
@Singleton
class SceneMusicStore internal constructor(
    context: Context,
    private val access: SceneTrackAccess,
    private val ioDispatcher: CoroutineDispatcher
) {
    /**
     * Tạo kho dùng trong ứng dụng.
     *
     * @param context Context của ứng dụng.
     */
    @Inject
    constructor(@ApplicationContext context: Context) : this(context, ContentTrackAccess(context), Dispatchers.IO)

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(read())

    /** Cài đặt hiện tại, phát lại ngay khi đổi. */
    val settings: StateFlow<SceneMusicSettings> = _settings.asStateFlow()

    /**
     * Bật hoặc tắt nhạc nền.
     *
     * @param enabled `true` để bật.
     */
    fun setEnabled(enabled: Boolean) = write { putBoolean(KEY_ENABLED, enabled) }

    /**
     * Đặt âm lượng nhạc.
     *
     * @param percent Từ 0 đến 100; ngoài khoảng thì được kéo về trong khoảng.
     */
    fun setVolume(percent: Int) = write { putInt(KEY_VOLUME, percent.coerceIn(0, 100)) }

    /**
     * Gán file nhạc cho một loại cảnh, giữ quyền đọc file mới và trả quyền file cũ nếu không còn loại nào dùng.
     *
     * @param mood Loại cảnh.
     * @param uri Địa chỉ file người dùng vừa chọn.
     */
    suspend fun setTrack(mood: SceneMood, uri: String) {
        // Ghi địa chỉ ngay rồi mới hỏi tên: file trên đám mây trả lời chậm, rời màn lúc đó không được mất lựa chọn.
        access.keep(uri)
        val previous = _settings.value.tracks[mood]
        write {
            putString(uriKey(mood), uri)
            if (previous?.uri != uri) remove(nameKey(mood))
            remove(unreadableKey(mood))
        }
        releaseIfUnused(previous?.uri)
        withContext(NonCancellable) {
            val name = withContext(ioDispatcher) { access.nameOf(uri) }
            if (_settings.value.tracks[mood]?.uri == uri) write { putString(nameKey(mood), name) }
        }
    }

    /**
     * Bỏ nhạc của một loại cảnh.
     *
     * @param mood Loại cảnh.
     */
    fun removeTrack(mood: SceneMood) {
        val previous = _settings.value.tracks[mood]?.uri
        write {
            remove(uriKey(mood))
            remove(nameKey(mood))
            remove(unreadableKey(mood))
        }
        releaseIfUnused(previous)
    }

    /**
     * Ghi lại file mở được hay không, cho mọi loại cảnh đang dùng file đó, để màn cài đặt báo.
     *
     * @param uri Địa chỉ file vừa phát.
     * @param unreadable `true` khi không mở được.
     */
    fun markUnreadable(uri: String, unreadable: Boolean) {
        val moods = _settings.value.tracks.filterValues { it.uri == uri && it.isUnreadable != unreadable }.keys
        if (moods.isEmpty()) return
        write { moods.forEach { putBoolean(unreadableKey(it), unreadable) } }
    }

    /**
     * Trả quyền đọc khi không còn loại cảnh nào dùng file.
     *
     * @param uri File vừa bị thay hoặc bỏ, `null` nếu trước đó chưa chọn.
     */
    private fun releaseIfUnused(uri: String?) {
        if (uri != null && _settings.value.tracks.values.none { it.uri == uri }) access.release(uri)
    }

    /**
     * Ghi thay đổi rồi phát cài đặt mới.
     *
     * @param change Thay đổi trên trình sửa SharedPreferences.
     */
    private fun write(change: SharedPreferences.Editor.() -> Unit) {
        prefs.edit { change() }
        _settings.value = read()
    }

    /**
     * Đọc cài đặt đã lưu.
     *
     * @return Cài đặt; mặc định tắt khi chưa lưu gì.
     */
    private fun read(): SceneMusicSettings = SceneMusicSettings(
        isEnabled = prefs.getBoolean(KEY_ENABLED, false),
        volumePercent = prefs.getInt(KEY_VOLUME, SceneMusicSettings.DEFAULT_VOLUME_PERCENT).coerceIn(0, 100),
        tracks = SceneMood.entries.mapNotNull { mood ->
            prefs.getString(uriKey(mood), null)?.let { uri ->
                mood to SceneTrack(
                    uri = uri,
                    name = prefs.getString(nameKey(mood), null),
                    isUnreadable = prefs.getBoolean(unreadableKey(mood), false)
                )
            }
        }.toMap()
    )

    private companion object {
        /** Đổi tên thì sửa cả `backup_rules.xml` và `data_extraction_rules.xml`. */
        const val PREFS_NAME = "scene_music_prefs"
        const val KEY_ENABLED = "enabled"
        const val KEY_VOLUME = "volume_percent"

        /**
         * Khóa lưu địa chỉ file.
         *
         * @param mood Loại cảnh.
         * @return Tên khóa.
         */
        fun uriKey(mood: SceneMood) = "uri_${mood.name}"

        /**
         * Khóa lưu tên file.
         *
         * @param mood Loại cảnh.
         * @return Tên khóa.
         */
        fun nameKey(mood: SceneMood) = "name_${mood.name}"

        /**
         * Khóa đánh dấu file không mở được.
         *
         * @param mood Loại cảnh.
         * @return Tên khóa.
         */
        fun unreadableKey(mood: SceneMood) = "unreadable_${mood.name}"
    }
}
