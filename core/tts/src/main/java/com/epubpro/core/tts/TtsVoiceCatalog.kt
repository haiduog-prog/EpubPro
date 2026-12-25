package com.epubpro.core.tts

import com.epubpro.domain.model.AiTtsBackend
import com.epubpro.domain.model.TtsSettings

/**
 * Thông tin một model giọng đọc AI offline thuộc bộ Sherpa-ONNX (tải lẻ từng giọng).
 *
 * @property id Mã định danh duy nhất của giọng đọc Sherpa.
 * @property displayName Tên hiển thị cho người dùng.
 * @property language Mã ngôn ngữ (hiện hỗ trợ `"vi"`).
 * @property downloadSize Dung lượng tải ước tính của từng giọng.
 * @property onnxFileName Tên file `.onnx` tương ứng trên repository.
 */
data class AiTtsVoiceModel(
    val id: String,
    val displayName: String,
    val language: String,
    val downloadSize: String,
    val onnxFileName: String,
)

/**
 * Thông tin một giọng mẫu preset trong gói dùng chung VieNeu-TTS v3-Nano (11 giọng).
 *
 * @property id Mã giọng đầy đủ kèm prefix `"vieneu:"` để không trùng ID với giọng Sherpa.
 * @property presetName Tên khóa gốc của preset trong `voices_v3_nano.json`.
 * @property displayName Tên hiển thị trên giao diện người dùng.
 * @property language Mã ngôn ngữ hỗ trợ (`"vi"`).
 * @property gender Giới tính giọng (`"male"` hoặc `"female"`).
 * @property region Vùng miền của giọng, hoặc `null` nếu không rõ.
 * @property style Phong cách đọc.
 * @property isPersonal Giọng do người dùng tự lưu, không thuộc bộ giọng gốc.
 */
data class VieNeuPresetVoiceInfo(
    val id: String,
    val presetName: String,
    val displayName: String,
    val language: String,
    val gender: String,
    val region: VoiceRegion?,
    val style: VoiceStyle,
    val isPersonal: Boolean = false,
)

/** Vùng miền của giọng đọc. Tên hiển thị nằm trong `strings.xml`. */
enum class VoiceRegion { NORTH, CENTRAL, SOUTH }

/** Phong cách đọc của giọng. Tên hiển thị nằm trong `strings.xml`. */
enum class VoiceStyle { NATURAL, STORYTELLING, NOVEL, NEWS }

/**
 * Danh mục tập trung các giọng đọc AI offline mà EpubPro hỗ trợ (Sherpa VITS và VieNeu-TTS v3-Nano).
 */
object TtsVoiceCatalog {
    private const val MODEL_BASE_URL =
        "https://huggingface.co/doof-ferb/nghitts-copy/resolve/main/sherpa-onnx"

    const val TOKENS_URL = "$MODEL_BASE_URL/tokens.txt"
    const val VIENEU_SHARED_PACKAGE_SIZE = "345 MB"
    const val DEFAULT_VIENEU_VOICE_ID = "${TtsSettings.VIENEU_VOICE_ID_PREFIX}Minh Quân"

    val aiVoices: List<AiTtsVoiceModel> = listOf(
        AiTtsVoiceModel("ngoc_ngan", "Ngọc Ngạn", "vi", "60.6 MB", "ngocngan3701.onnx"),
        AiTtsVoiceModel("quang_minh", "Quang Minh", "vi", "60.6 MB", "minhquang.onnx"),
        AiTtsVoiceModel("ngoc_huyen", "Ngọc Huyền", "vi", "60.6 MB", "ngochuyen.onnx"),
        AiTtsVoiceModel("ngoc_huyen_new", "Ngọc Huyền (Bản mới)", "vi", "60.6 MB", "ngochuyennew.onnx"),
        AiTtsVoiceModel("phuong_mai", "Phương Mai", "vi", "60.6 MB", "maiphuong.onnx"),
        AiTtsVoiceModel("lac_phi", "Lạc Phi", "vi", "60.6 MB", "lacphi.onnx"),
        AiTtsVoiceModel("duy", "Duy", "vi", "60.6 MB", "duyoryx3175.onnx"),
        AiTtsVoiceModel("vais1000", "Minh Khang", "vi", "60.6 MB", "minhkhang.onnx"),
        AiTtsVoiceModel("ban_mai", "Ban Mai", "vi", "60.6 MB", "banmai.onnx"),
        AiTtsVoiceModel("chieu_thanh", "Chiếu Thành", "vi", "60.6 MB", "chieuthanh.onnx"),
        AiTtsVoiceModel("manh_dung", "Mạnh Dũng", "vi", "60.6 MB", "manhdung.onnx"),
        AiTtsVoiceModel("minh_thu", "Minh Thu", "vi", "60.6 MB", "minhthu.onnx"),
        AiTtsVoiceModel("my_tam_2", "Mỹ Tâm (Bản 2)", "vi", "60.6 MB", "mytam2.onnx"),
        AiTtsVoiceModel("my_tam_2794", "Mỹ Tâm (Bản 2794)", "vi", "60.6 MB", "mytam2794.onnx"),
        AiTtsVoiceModel("phuong_trang", "Phương Trang", "vi", "60.6 MB", "phuongtrang.onnx"),
        AiTtsVoiceModel("tai_an_2", "Tài An (Bản 2)", "vi", "60.6 MB", "taian2.onnx"),
        AiTtsVoiceModel("tai_an_4", "Tài An (Bản 4)", "vi", "60.6 MB", "taian4.onnx"),
        AiTtsVoiceModel("thanh_phuong", "Thanh Phương", "vi", "60.6 MB", "thanhphuong2.onnx"),
        AiTtsVoiceModel("thien_tam", "Thiện Tâm", "vi", "60.6 MB", "thientam.onnx"),
        AiTtsVoiceModel("tran_thanh", "Trấn Thành", "vi", "60.6 MB", "tranthanh3870.onnx"),
        AiTtsVoiceModel("viet_thao", "Việt Thảo", "vi", "60.6 MB", "vietthao3886.onnx"),
        AiTtsVoiceModel("calm_woman", "Calm Woman", "vi", "60.6 MB", "calmwoman3688.onnx"),
        AiTtsVoiceModel("deep_man", "Deep Man", "vi", "60.6 MB", "deepman3909.onnx"),
        AiTtsVoiceModel("adam", "Adam", "vi", "60.6 MB", "adam1.onnx"),
        AiTtsVoiceModel("yan_new", "Yan", "vi", "60.6 MB", "yannew.onnx"),
    )

    /**
     * 11 giọng preset chính thức của gói VieNeu-TTS v3-Nano (`voices_v3_nano.json`).
     */
    val vieNeuVoices: List<VieNeuPresetVoiceInfo> = listOf(
        vieNeuEntry("Minh Quân", "male", VoiceRegion.NORTH, VoiceStyle.NATURAL),
        vieNeuEntry("Mạnh Dũng", "male", VoiceRegion.NORTH, VoiceStyle.NATURAL),
        vieNeuEntry("Anh Khôi", "male", VoiceRegion.NORTH, VoiceStyle.STORYTELLING),
        vieNeuEntry("Đức Trí", "male", VoiceRegion.NORTH, VoiceStyle.NOVEL),
        vieNeuEntry("Hữu Quân", "male", VoiceRegion.NORTH, VoiceStyle.NEWS),
        vieNeuEntry("Mỹ Duyên", "female", VoiceRegion.NORTH, VoiceStyle.NOVEL),
        vieNeuEntry("Ái Hân", "female", VoiceRegion.SOUTH, VoiceStyle.NEWS),
        vieNeuEntry("Xuân Tiên", "female", VoiceRegion.NORTH, VoiceStyle.NEWS),
        vieNeuEntry("Mai Anh", "female", VoiceRegion.NORTH, VoiceStyle.NEWS),
        vieNeuEntry("Trúc Ly", "female", VoiceRegion.NORTH, VoiceStyle.NATURAL),
        vieNeuEntry("Adam", "male", VoiceRegion.SOUTH, VoiceStyle.NATURAL),
    )

    const val VIENEU_TURBO_PACKAGE_SIZE = "275 MB"
    const val DEFAULT_VIENEU_TURBO_VOICE_ID = "${TtsSettings.VIENEU_TURBO_VOICE_ID_PREFIX}Hải Đăng"

    /**
     * Giọng VieNeu-TTS v3 Turbo: giọng người dùng tự lưu (`voices_v3_turbo_user.json`) đứng đầu, sau đó 25
     * preset chính thức (`voices_v3_turbo.json`, theo thứ tự `featured` của SDK). [VieNeuPresetVoiceInfo.presetName]
     * là khoá preset trong JSON.
     */
    val vieNeuTurboVoices: List<VieNeuPresetVoiceInfo> = listOf(
        turboEntry("Vie_ThuyTrang", "female", null, VoiceStyle.STORYTELLING, displayName = "Thùy Trang", isPersonal = true),
        turboEntry("Hải Đăng", "male", VoiceRegion.NORTH, VoiceStyle.NATURAL),
        turboEntry("Adam bựa", "male", VoiceRegion.NORTH, VoiceStyle.NATURAL),
        turboEntry("Trúc Ly", "female", VoiceRegion.NORTH, VoiceStyle.NATURAL),
        turboEntry("Thiện Minh", "male", VoiceRegion.NORTH, VoiceStyle.STORYTELLING),
        turboEntry("Mai Anh", "female", VoiceRegion.NORTH, VoiceStyle.NEWS),
        turboEntry("Thùy Dung", "female", VoiceRegion.SOUTH, VoiceStyle.NEWS),
        turboEntry("Thiền Tâm Đức", "male", VoiceRegion.NORTH, VoiceStyle.STORYTELLING),
        turboEntry("Ngọc Huyền", "female", VoiceRegion.NORTH, VoiceStyle.NATURAL),
        turboEntry("Quang Sơn", "male", VoiceRegion.CENTRAL, VoiceStyle.NATURAL),
        turboEntry("Ngọc Trân", "female", VoiceRegion.CENTRAL, VoiceStyle.NATURAL),
        turboEntry("Minh Đức", "male", VoiceRegion.NORTH, VoiceStyle.NEWS),
        turboEntry("Phạm Tuyên", "male", VoiceRegion.NORTH, VoiceStyle.NATURAL),
        turboEntry("Thái Sơn", "male", VoiceRegion.SOUTH, VoiceStyle.STORYTELLING),
        turboEntry("Xuân Vĩnh", "male", VoiceRegion.NORTH, VoiceStyle.NATURAL),
        turboEntry("Thanh Bình", "male", VoiceRegion.NORTH, VoiceStyle.STORYTELLING),
        turboEntry("Ngọc Linh", "female", VoiceRegion.NORTH, VoiceStyle.STORYTELLING),
        turboEntry("Đoan Trang", "female", VoiceRegion.NORTH, VoiceStyle.NATURAL),
        turboEntry("Thục Đoan", "female", VoiceRegion.SOUTH, VoiceStyle.STORYTELLING),
        turboEntry("Minh Triết", "male", VoiceRegion.SOUTH, VoiceStyle.NEWS),
        turboEntry("Mỹ Duyên", "female", VoiceRegion.SOUTH, VoiceStyle.NOVEL),
        turboEntry("Quỳnh Anh", "female", VoiceRegion.NORTH, VoiceStyle.NOVEL),
        turboEntry("Đức Trí", "male", VoiceRegion.SOUTH, VoiceStyle.NOVEL),
        turboEntry("Kim Thanh", "female", VoiceRegion.SOUTH, VoiceStyle.NOVEL),
        turboEntry("Adam", "male", VoiceRegion.SOUTH, VoiceStyle.NATURAL),
        turboEntry("Quốc Tuấn", "male", VoiceRegion.NORTH, VoiceStyle.NATURAL),
    )

    /**
     * Tìm giọng VieNeu-TTS v3 Turbo theo ID (`"vieneu-turbo:..."`) hoặc tên preset gốc.
     *
     * @param id Mã giọng có hoặc không có prefix `"vieneu-turbo:"`.
     * @return [VieNeuPresetVoiceInfo] khớp, hoặc `null` nếu không có trong catalog.
     */
    fun findVieNeuTurbo(id: String?): VieNeuPresetVoiceInfo? {
        val raw = id?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val targetName = raw.removePrefix(TtsSettings.VIENEU_TURBO_VOICE_ID_PREFIX)
        return vieNeuTurboVoices.firstOrNull { it.id == raw || it.presetName == targetName }
    }

    /**
     * Tìm model giọng Sherpa VITS theo [id].
     *
     * @param id Mã giọng đọc cần tra cứu.
     * @return [AiTtsVoiceModel] tương ứng hoặc `null` nếu không tìm thấy.
     */
    fun find(id: String?): AiTtsVoiceModel? = id?.let { voiceId ->
        aiVoices.firstOrNull { it.id == voiceId }
    }

    /**
     * Lấy danh sách giọng Sherpa VITS hỗ trợ ngôn ngữ [language].
     *
     * @param language Mã ngôn ngữ ISO (ví dụ `"vi"`).
     * @return Danh sách [AiTtsVoiceModel] phù hợp.
     */
    fun forLanguage(language: String): List<AiTtsVoiceModel> =
        aiVoices.filter { it.language.equals(language, ignoreCase = true) }

    /**
     * Tạo URL tải file `.onnx` cho một model Sherpa VITS.
     *
     * @param model Thông tin model cần tải.
     * @return Đường dẫn URL đầy đủ của file model.
     */
    fun modelUrl(model: AiTtsVoiceModel): String = "$MODEL_BASE_URL/${model.onnxFileName}"

    /**
     * Tìm thông tin giọng preset VieNeu-TTS v3-Nano theo ID (`"vieneu:..."`) hoặc tên preset gốc.
     *
     * @param id Mã giọng có hoặc không có prefix `"vieneu:"`.
     * @return [VieNeuPresetVoiceInfo] khớp chính xác, hoặc `null` nếu không tồn tại trong catalog.
     */
    fun findVieNeu(id: String?): VieNeuPresetVoiceInfo? {
        val raw = id?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val targetName = raw.removePrefix(TtsSettings.VIENEU_VOICE_ID_PREFIX)
        return vieNeuVoices.firstOrNull { it.id == raw || it.presetName == targetName }
    }

    /**
     * Lấy danh sách 11 giọng preset VieNeu-TTS hỗ trợ ngôn ngữ [language].
     *
     * @param language Mã ngôn ngữ ISO (ví dụ `"vi"`).
     * @return Danh sách [VieNeuPresetVoiceInfo] khả dụng.
     */
    fun vieNeuForLanguage(language: String): List<VieNeuPresetVoiceInfo> =
        vieNeuVoices.filter { it.language.equals(language, ignoreCase = true) }

    /**
     * Kiểm tra mã [id] có thuộc backend VieNeu-TTS hay không.
     *
     * @param id Mã giọng cần kiểm tra.
     * @return `true` nếu [id] bắt đầu bằng `"vieneu:"`.
     */
    fun isVieNeuVoice(id: String?): Boolean = TtsSettings.isVieNeuVoiceId(id)

    /**
     * Xác định backend AI TTS ([AiTtsBackend]) tương ứng với [id].
     *
     * @param id Mã giọng đọc cần kiểm tra.
     * @return [AiTtsBackend.VIENEU_NANO], [AiTtsBackend.SHERPA_VITS], hoặc `null` nếu không phải giọng AI catalog.
     */
    fun findBackend(id: String?): AiTtsBackend? = when {
        TtsSettings.isVieNeuTurboVoiceId(id) -> AiTtsBackend.VIENEU_TURBO.takeIf { findVieNeuTurbo(id) != null }
        TtsSettings.isVieNeuVoiceId(id) -> AiTtsBackend.VIENEU_NANO
        find(id) != null -> AiTtsBackend.SHERPA_VITS
        else -> null
    }

    /**
     * Tạo một mục giọng VieNeu-TTS v3 Turbo với ID chuẩn hoá kèm prefix `"vieneu-turbo:"`.
     *
     * @param presetName Khoá preset trong file JSON giọng Turbo.
     * @param gender Giới tính (`"male"` / `"female"`).
     * @param region Vùng miền của giọng, hoặc `null` nếu không rõ.
     * @param style Phong cách đọc.
     * @param displayName Tên hiển thị (mặc định trùng [presetName]).
     * @param isPersonal Giọng do người dùng tự lưu.
     * @return Đối tượng [VieNeuPresetVoiceInfo] hoàn chỉnh.
     */
    private fun turboEntry(
        presetName: String,
        gender: String,
        region: VoiceRegion?,
        style: VoiceStyle,
        displayName: String = presetName,
        isPersonal: Boolean = false,
    ): VieNeuPresetVoiceInfo = VieNeuPresetVoiceInfo(
        id = "${TtsSettings.VIENEU_TURBO_VOICE_ID_PREFIX}$presetName",
        presetName = presetName,
        displayName = displayName,
        language = "vi",
        gender = gender,
        region = region,
        style = style,
        isPersonal = isPersonal,
    )

    /**
     * Tạo nhanh một mục [VieNeuPresetVoiceInfo] với ID chuẩn hoá kèm prefix `"vieneu:"`.
     *
     * @param presetName Tên gốc của preset trong `voices_v3_nano.json`.
     * @param gender Giới tính (`"male"` / `"female"`).
     * @param region Vùng miền của giọng.
     * @param style Phong cách đọc.
     * @return Đối tượng [VieNeuPresetVoiceInfo] hoàn chỉnh.
     */
    private fun vieNeuEntry(
        presetName: String,
        gender: String,
        region: VoiceRegion,
        style: VoiceStyle,
    ): VieNeuPresetVoiceInfo = VieNeuPresetVoiceInfo(
        id = "${TtsSettings.VIENEU_VOICE_ID_PREFIX}$presetName",
        presetName = presetName,
        displayName = presetName,
        language = "vi",
        gender = gender,
        region = region,
        style = style,
    )
}
