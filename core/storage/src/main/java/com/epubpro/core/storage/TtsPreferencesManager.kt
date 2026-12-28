package com.epubpro.core.storage

import android.content.Context
import android.content.SharedPreferences
import com.epubpro.domain.model.ReadingRhythm
import com.epubpro.domain.model.TtsSettings
import com.epubpro.domain.model.VieNeuQualityPreset
import com.epubpro.domain.model.normalizedForPlayback
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.ceil
import androidx.core.content.edit

@Singleton
open class TtsPreferencesManager @Inject constructor(
    @ApplicationContext context: Context
) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("tts_settings_prefs", Context.MODE_PRIVATE)

    private val _settingsFlow = kotlinx.coroutines.flow.MutableStateFlow(getSettings())
    open val settingsFlow: kotlinx.coroutines.flow.StateFlow<TtsSettings> = _settingsFlow.asStateFlow()

    open fun getSettings(): TtsSettings {
        val isConfigured = prefs.getBoolean(KEY_IS_CONFIGURED, false)
        val isAiVoice = prefs.getBoolean(KEY_IS_AI_VOICE, false)
        val language = prefs.getString(KEY_LANGUAGE, "vi") ?: "vi"
        val voiceId = prefs.getString(KEY_VOICE_ID, null)
        val speed = prefs.getFloat(KEY_SPEED, 1.0f)
        val pitch = prefs.getFloat(KEY_PITCH, 1.0f)
        val vieNeuPreset = parsePreset(prefs.getString(KEY_VIENEU_PRESET, VieNeuQualityPreset.FAST.name))
        val vieNeuSteps = prefs.getInt(KEY_VIENEU_STEPS, TtsSettings.DEFAULT_VIENEU_STEPS)
        val vieNeuCfg = prefs.getFloat(KEY_VIENEU_CFG, TtsSettings.DEFAULT_VIENEU_CFG)
        val vieNeuSway = prefs.getFloat(KEY_VIENEU_SWAY, TtsSettings.DEFAULT_VIENEU_SWAY)
        val vieNeuThreads = prefs.getInt(KEY_VIENEU_THREADS, TtsSettings.DEFAULT_VIENEU_THREADS)

        return TtsSettings(
            isConfigured = isConfigured,
            isAiVoice = isAiVoice,
            language = language,
            voiceId = voiceId,
            speed = speed,
            pitch = pitch,
            vieNeuPreset = vieNeuPreset,
            vieNeuSteps = vieNeuSteps,
            vieNeuCfg = vieNeuCfg,
            vieNeuSway = vieNeuSway,
            vieNeuThreads = vieNeuThreads,
            dialogueVoiceId = prefs.getString(KEY_DIALOGUE_VOICE_ID, null),
            femaleDialogueVoiceId = prefs.getString(KEY_FEMALE_DIALOGUE_VOICE_ID, null),
            readsWithEmotion = prefs.getBoolean(KEY_READS_WITH_EMOTION, false),
            rhythm = prefs.getString(KEY_RHYTHM, null)
                ?.let { name -> ReadingRhythm.entries.firstOrNull { it.name == name } }
                ?: ReadingRhythm.OFF
        ).normalizedForPlayback()
    }

    open fun saveSettings(settings: TtsSettings) {
        val normalizedSettings = settings.normalizedForPlayback()
        prefs.edit {
            putBoolean(KEY_IS_CONFIGURED, normalizedSettings.isConfigured)
                .putBoolean(KEY_IS_AI_VOICE, normalizedSettings.isAiVoice)
                .putString(KEY_LANGUAGE, normalizedSettings.language)
                .putString(KEY_VOICE_ID, normalizedSettings.voiceId)
                .putFloat(KEY_SPEED, normalizedSettings.speed)
                .putFloat(KEY_PITCH, normalizedSettings.pitch)
                .putString(KEY_VIENEU_PRESET, normalizedSettings.vieNeuPreset.name)
                .putInt(KEY_VIENEU_STEPS, normalizedSettings.vieNeuSteps)
                .putFloat(KEY_VIENEU_CFG, normalizedSettings.vieNeuCfg)
                .putFloat(KEY_VIENEU_SWAY, normalizedSettings.vieNeuSway)
                .putInt(KEY_VIENEU_THREADS, normalizedSettings.vieNeuThreads)
                .putString(KEY_DIALOGUE_VOICE_ID, normalizedSettings.dialogueVoiceId)
                .putString(KEY_FEMALE_DIALOGUE_VOICE_ID, normalizedSettings.femaleDialogueVoiceId)
                .putBoolean(KEY_READS_WITH_EMOTION, normalizedSettings.readsWithEmotion)
                .putString(KEY_RHYTHM, normalizedSettings.rhythm.name)
        }
        _settingsFlow.value = normalizedSettings
    }

    /** Nút trước/sau trên tai nghe, màn hình khóa và thông báo chuyển cả chương thay vì từng câu. */
    open var mediaButtonsSkipChapter: Boolean
        get() = prefs.getBoolean(KEY_MEDIA_BUTTONS_SKIP_CHAPTER, false)
        set(value) = prefs.edit { putBoolean(KEY_MEDIA_BUTTONS_SKIP_CHAPTER, value) }

    /** Nút sau trên tai nghe lưu câu đang nghe thay vì chuyển câu hay chương. */
    open var headsetNextMarksPlace: Boolean
        get() = prefs.getBoolean(KEY_HEADSET_NEXT_MARKS_PLACE, false)
        set(value) = prefs.edit { putBoolean(KEY_HEADSET_NEXT_MARKS_PLACE, value) }

    /** Nghe tiếp sau một lúc nghỉ thì đọc lại vài câu trước đó. */
    open var rewindsAfterBreak: Boolean
        get() = prefs.getBoolean(KEY_REWINDS_AFTER_BREAK, true)
        set(value) = prefs.edit { putBoolean(KEY_REWINDS_AFTER_BREAK, value) }

    /** Giọng đọc nhỏ dần trong nửa phút cuối trước khi hẹn giờ dừng. */
    open var fadesBeforeSleep: Boolean
        get() = prefs.getBoolean(KEY_FADES_BEFORE_SLEEP, false)
        set(value) = prefs.edit { putBoolean(KEY_FADES_BEFORE_SLEEP, value) }

    /** Lúc bắt đầu đọc câu gần nhất (epoch ms), `0` khi chưa ghi lần nào. */
    open var lastHeardAt: Long
        get() = prefs.getLong(KEY_LAST_HEARD_AT, 0L)
        set(value) = prefs.edit { putLong(KEY_LAST_HEARD_AT, value) }

    /** Lần nghe bị máy tắt giữa chừng gần nhất đã báo cho người dùng (epoch ms). */
    open var acknowledgedInterruptionAt: Long
        get() = prefs.getLong(KEY_ACKNOWLEDGED_INTERRUPTION_AT, 0L)
        set(value) = prefs.edit { putLong(KEY_ACKNOWLEDGED_INTERRUPTION_AT, value) }

    /**
     * Lấy tốc độ đọc thật đã đo của giọng đang chọn.
     *
     * @param settings Cài đặt giọng đọc.
     * @return Số ký tự mỗi giây ở tốc độ 1.0, làm tròn lên; `null` khi chưa đo.
     */
    open fun measuredPaceOf(settings: TtsSettings): Int? =
        prefs.getFloat(paceKey(settings), 0f).takeIf { it > 0f }?.let { ceil(it).toInt() }

    /**
     * Ghi một lần đo tốc độ đọc, trung bình với lần trước để một đoạn lạ không làm lệch hẳn.
     *
     * @param settings Cài đặt giọng đọc lúc đo.
     * @param charactersPerSecond Số ký tự mỗi giây ở tốc độ 1.0.
     */
    open fun recordPace(settings: TtsSettings, charactersPerSecond: Float) {
        val key = paceKey(settings)
        val previous = prefs.getFloat(key, 0f)
        prefs.edit { putFloat(key, if (previous > 0f) (previous + charactersPerSecond) / 2 else charactersPerSecond) }
    }

    private fun paceKey(settings: TtsSettings) = "pace_${settings.isAiVoice}_${settings.voiceId}_${settings.rhythm}"

    fun saveLastTtsChunkIndex(bookId: String, chapterIndex: Int, chunkIndex: Int) {
        prefs.edit { putInt("tts_chunk_${bookId}_$chapterIndex", chunkIndex) }
    }

    fun getLastTtsChunkIndex(bookId: String, chapterIndex: Int): Int {
        return prefs.getInt("tts_chunk_${bookId}_$chapterIndex", 0)
    }

    /**
     * Chuyển chuỗi tên preset đã lưu sang [VieNeuQualityPreset] an toàn khi gặp dữ liệu cũ/lạ.
     *
     * @param raw Tên enum đã lưu trong SharedPreferences.
     * @return Giá trị [VieNeuQualityPreset] hợp lệ hoặc mặc định [VieNeuQualityPreset.FAST].
     */
    private fun parsePreset(raw: String?): VieNeuQualityPreset =
        raw?.let { name -> runCatching { VieNeuQualityPreset.valueOf(name) }.getOrNull() }
            ?: VieNeuQualityPreset.FAST

    companion object {
        private const val KEY_IS_CONFIGURED = "is_configured"
        private const val KEY_IS_AI_VOICE = "is_ai_voice"
        private const val KEY_LANGUAGE = "language"
        private const val KEY_VOICE_ID = "voice_id"
        private const val KEY_SPEED = "speed"
        private const val KEY_PITCH = "pitch"
        private const val KEY_VIENEU_PRESET = "vieneu_preset"
        private const val KEY_VIENEU_STEPS = "vieneu_steps"
        private const val KEY_VIENEU_CFG = "vieneu_cfg"
        private const val KEY_VIENEU_SWAY = "vieneu_sway"
        private const val KEY_VIENEU_THREADS = "vieneu_threads"
        private const val KEY_DIALOGUE_VOICE_ID = "dialogue_voice_id"
        private const val KEY_FEMALE_DIALOGUE_VOICE_ID = "female_dialogue_voice_id"
        private const val KEY_READS_WITH_EMOTION = "reads_with_emotion"
        private const val KEY_RHYTHM = "reading_rhythm"
        private const val KEY_MEDIA_BUTTONS_SKIP_CHAPTER = "media_buttons_skip_chapter"
        private const val KEY_HEADSET_NEXT_MARKS_PLACE = "headset_next_marks_place"
        private const val KEY_REWINDS_AFTER_BREAK = "rewinds_after_break"
        private const val KEY_FADES_BEFORE_SLEEP = "fades_before_sleep"
        private const val KEY_LAST_HEARD_AT = "last_heard_at"
        private const val KEY_ACKNOWLEDGED_INTERRUPTION_AT = "acknowledged_interruption_at"
    }
}
