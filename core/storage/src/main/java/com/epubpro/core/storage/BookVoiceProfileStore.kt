package com.epubpro.core.storage

import android.content.Context
import androidx.core.content.edit
import com.epubpro.domain.model.BookVoiceProfile
import com.epubpro.domain.model.ListeningPace
import com.epubpro.domain.model.NarratorVoice
import com.epubpro.domain.model.ReadingRhythm
import com.epubpro.domain.model.TtsSettings
import com.epubpro.domain.model.VieNeuQualityPreset
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import org.json.JSONException
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Giữ giọng đọc riêng của từng sách và cho biết cài đặt thật sự dùng để đọc một sách.
 *
 * Dữ liệu nhỏ và cần đọc ngay trên main thread lúc bắt đầu nghe nên nằm trong SharedPreferences, nạp hết vào bộ nhớ.
 */
@Singleton
class BookVoiceProfileStore @Inject constructor(
    @ApplicationContext context: Context,
    private val defaults: TtsPreferencesManager
) {
    private val prefs = context.getSharedPreferences("book_voice_profiles", Context.MODE_PRIVATE)
    private val _profiles = MutableStateFlow(readAll())

    /** Giọng riêng của mọi sách, khóa là ID sách. Sách không có trong đây thì dùng cài đặt chung. */
    val profiles: StateFlow<Map<String, BookVoiceProfile>> = _profiles.asStateFlow()

    /**
     * Lấy cài đặt dùng để đọc một sách.
     *
     * @param bookId ID sách, hoặc ID của phiên nghe truyện online.
     * @return Cài đặt chung đã ghép giọng riêng của sách.
     */
    fun settingsFor(bookId: String): TtsSettings = resolve(bookId, _profiles.value, defaults.getSettings())

    /**
     * Lấy tốc độ nghe của một sách để ước tính thời gian nghe.
     *
     * @param bookId ID sách, hoặc ID của phiên nghe truyện online.
     * @return Tốc độ đang chọn, kèm tốc độ thật của giọng nếu đã đo được.
     */
    fun paceFor(bookId: String): ListeningPace {
        val settings = settingsFor(bookId)
        return ListeningPace(settings.speed, settings.rhythm, defaults.measuredPaceOf(settings))
    }

    /**
     * Theo dõi cài đặt dùng để đọc một sách.
     *
     * @param bookId ID sách, hoặc ID của phiên nghe truyện online.
     * @return Cài đặt hiện tại rồi mỗi lần cài đặt chung hoặc giọng riêng đổi.
     */
    fun observeSettings(bookId: String): Flow<TtsSettings> =
        combine(defaults.settingsFlow, _profiles) { settings, profiles -> resolve(bookId, profiles, settings) }
            .distinctUntilChanged()

    /**
     * Lưu cài đặt người dùng vừa chọn trong lúc nghe một sách.
     *
     * @param bookId ID sách.
     * @param settings Cài đặt đầy đủ vừa chọn.
     * @param isBookOnly `true` để chỉ áp dụng cho sách này; `false` thì đổi cài đặt chung và bỏ giọng riêng của sách.
     */
    fun saveSettings(bookId: String, settings: TtsSettings, isBookOnly: Boolean) {
        if (isBookOnly) {
            val current = defaults.getSettings()
            put(bookId, BookVoiceProfile.from(settings, current))
            // Chọn giọng cho một sách cũng là đã thiết lập xong, không hỏi lại ở sách khác.
            if (!current.isConfigured) defaults.saveSettings(current.copy(isConfigured = true))
        } else {
            defaults.saveSettings(settings)
            remove(bookId)
        }
    }

    /**
     * Ghi giọng riêng của một sách.
     *
     * @param bookId ID sách.
     * @param profile Giọng riêng; được giữ cả khi trống để biết sách đang để riêng.
     */
    @Synchronized
    fun put(bookId: String, profile: BookVoiceProfile) {
        prefs.edit { putString(bookId, encode(profile).toString()) }
        _profiles.value = _profiles.value + (bookId to profile)
    }

    /**
     * Bỏ giọng riêng, sách trở lại dùng cài đặt chung.
     *
     * @param bookId ID sách.
     */
    @Synchronized
    fun remove(bookId: String) {
        if (bookId !in _profiles.value) return
        prefs.edit { remove(bookId) }
        _profiles.value = _profiles.value - bookId
    }

    /**
     * Chép giọng riêng sang sách khác nếu sách đó chưa có, dùng khi truyện đang nghe online được tải về máy.
     *
     * @param fromId ID sách nguồn.
     * @param toId ID sách đích.
     */
    @Synchronized
    fun copyIfMissing(fromId: String, toId: String) {
        val profile = _profiles.value[fromId] ?: return
        if (toId !in _profiles.value) put(toId, profile)
    }

    /**
     * Ghép giọng riêng của sách lên cài đặt chung.
     *
     * @param bookId ID sách.
     * @param profiles Giọng riêng của mọi sách.
     * @param settings Cài đặt chung.
     * @return Cài đặt dùng để đọc sách.
     */
    private fun resolve(bookId: String, profiles: Map<String, BookVoiceProfile>, settings: TtsSettings): TtsSettings =
        profiles[bookId]?.resolve(settings) ?: settings

    /**
     * Nạp mọi giọng riêng đã lưu.
     *
     * @return Giọng riêng theo ID sách; mục hỏng bị bỏ qua.
     */
    private fun readAll(): Map<String, BookVoiceProfile> = prefs.all.mapNotNull { (bookId, value) ->
        val profile = (value as? String)?.let {
            try {
                decode(JSONObject(it))
            } catch (_: JSONException) {
                null
            }
        }
        profile?.let { bookId to it }
    }.toMap()

    companion object {
        /**
         * Đổi giọng riêng thành JSON; phần theo cài đặt chung thì không ghi.
         *
         * @param profile Giọng riêng của sách.
         * @return Đối tượng JSON, dùng chung cho bộ nhớ máy và bản sao lưu.
         */
        fun encode(profile: BookVoiceProfile): JSONObject = JSONObject().apply {
            profile.narrator?.let { narrator ->
                put(
                    "narrator",
                    JSONObject()
                        .put("isAi", narrator.isAiVoice)
                        .put("language", narrator.language)
                        .putOpt("voice", narrator.voiceId)
                )
            }
            profile.speed?.let { put("speed", it.toDouble()) }
            profile.pitch?.let { put("pitch", it.toDouble()) }
            profile.vieNeuPreset?.let { put("preset", it.name) }
            putOpt("dialogueVoice", profile.dialogueVoiceId)
            putOpt("femaleDialogueVoice", profile.femaleDialogueVoiceId)
            putOpt("emotion", profile.readsWithEmotion)
            profile.rhythm?.let { put("rhythm", it.name) }
        }

        /**
         * Đọc lại giọng riêng từ JSON.
         *
         * @param json Đối tượng tạo bằng [encode].
         * @return Giọng riêng; phần thiếu hoặc lạ thì theo cài đặt chung.
         */
        fun decode(json: JSONObject): BookVoiceProfile = BookVoiceProfile(
            narrator = json.optJSONObject("narrator")?.let {
                NarratorVoice(
                    isAiVoice = it.optBoolean("isAi"),
                    language = it.optString("language", "vi"),
                    voiceId = it.stringOrNull("voice")
                )
            },
            speed = json.floatOrNull("speed"),
            pitch = json.floatOrNull("pitch"),
            vieNeuPreset = json.stringOrNull("preset")?.let { name ->
                VieNeuQualityPreset.entries.firstOrNull { it.name == name }
            },
            dialogueVoiceId = json.stringOrNull("dialogueVoice"),
            femaleDialogueVoiceId = json.stringOrNull("femaleDialogueVoice"),
            readsWithEmotion = if (json.has("emotion")) json.optBoolean("emotion") else null,
            rhythm = json.stringOrNull("rhythm")?.let { name ->
                ReadingRhythm.entries.firstOrNull { it.name == name }
            }
        )

        /**
         * Đọc một chuỗi có thể thiếu.
         *
         * @param key Tên trường.
         * @return Giá trị, `null` khi không có trường.
         */
        private fun JSONObject.stringOrNull(key: String): String? =
            if (has(key) && !isNull(key)) optString(key) else null

        /**
         * Đọc một số thực có thể thiếu.
         *
         * @param key Tên trường.
         * @return Giá trị, `null` khi không có trường hoặc không phải số.
         */
        private fun JSONObject.floatOrNull(key: String): Float? =
            optDouble(key).takeUnless { it.isNaN() }?.toFloat()
    }
}
