package com.epubpro.feature.reader.cast

import com.epubpro.domain.model.CharacterVoice
import java.text.Normalizer

/**
 * Một dòng trong bảng giọng nhân vật.
 *
 * @property person Nhân vật; tên gợi ý chưa lưu thì chưa có giọng hay cách gọi khác.
 * @property speechCount Số lần nói trong phần đã quét, `null` khi không phải tên được gợi ý.
 */
data class CastRow(val person: CharacterVoice, val speechCount: Int? = null)

/**
 * Các phép sửa trên bảng nhân vật. Hàm thuần: nhận bảng đang lưu, trả bảng mới. Người chỉ mới được gợi ý (chưa có
 * trong bảng) được thêm vào ngay khi có thao tác đầu tiên với họ.
 */
object CastEditor {

    private const val MAX_NAME_LENGTH = 40

    /**
     * Ghép bảng đã lưu với tên gợi ý: người đã gán giọng trước, rồi người đã lưu, rồi tên gợi ý.
     *
     * @param cast Bảng đã lưu.
     * @param suggestions Tên gợi ý theo thứ tự ưu tiên.
     * @param hidden Khóa tên người đọc vừa bỏ khỏi danh sách.
     * @return Các dòng để hiển thị.
     */
    fun rows(cast: List<CharacterVoice>, suggestions: List<NameCandidate>, hidden: Set<String>): List<CastRow> {
        val spoken = suggestions.associate { CharacterVoice.nameKey(it.name) to it.speechCount }
        val saved = cast.sortedBy { it.voiceId == null }.map { person ->
            val counts = person.allNames.mapNotNull { spoken[CharacterVoice.nameKey(it)] }
            CastRow(person, counts.takeIf { it.isNotEmpty() }?.sum())
        }
        val known = cast.flatMapTo(HashSet()) { person -> person.allNames.map(CharacterVoice::nameKey) }
        val suggested = suggestions
            .filterNot { CharacterVoice.nameKey(it.name).let { key -> key in known || key in hidden } }
            .map { CastRow(CharacterVoice(it.name), it.speechCount) }
        return saved + suggested
    }

    /**
     * Gán hoặc bỏ giọng của một người.
     *
     * @param cast Bảng đang lưu.
     * @param name Tên của người đó.
     * @param voiceId Giọng mới; `null` là giống giọng lời thoại.
     * @return Bảng mới.
     */
    fun assignVoice(cast: List<CharacterVoice>, name: String, voiceId: String?): List<CharacterVoice> =
        withPerson(cast, name).map { if (it.isNamed(name)) it.copy(voiceId = voiceId) else it }

    /**
     * Thêm một tên nhập tay.
     *
     * @param cast Bảng đang lưu.
     * @param input Chữ người đọc gõ.
     * @return Bảng mới; giữ nguyên khi tên rỗng, quá dài hoặc đã có.
     */
    fun add(cast: List<CharacterVoice>, input: String): List<CharacterVoice> {
        val name = Normalizer.normalize(input.trim().replace(Regex("""\s+"""), " "), Normalizer.Form.NFC)
        return if (name.isEmpty() || name.length > MAX_NAME_LENGTH) cast else withPerson(cast, name)
    }

    /**
     * Gộp một người vào người khác: tên và các cách gọi của người đó thành cách gọi khác của đích.
     *
     * @param cast Bảng đang lưu.
     * @param source Tên người bị gộp.
     * @param target Tên người giữ lại.
     * @return Bảng mới. Đích giữ giọng của mình; chưa có giọng thì nhận giọng của người bị gộp.
     */
    fun merge(cast: List<CharacterVoice>, source: String, target: String): List<CharacterVoice> {
        val full = withPerson(withPerson(cast, source), target)
        val from = full.first { it.isNamed(source) }
        val into = full.first { it.isNamed(target) }
        if (from == into) return cast
        val merged = into.copy(aliases = into.aliases + from.allNames, voiceId = into.voiceId ?: from.voiceId)
        return full.mapNotNull {
            when (it) {
                from -> null
                into -> merged
                else -> it
            }
        }
    }

    /**
     * Tách một cách gọi khác thành người riêng, chưa có giọng.
     *
     * @param cast Bảng đang lưu.
     * @param alias Cách gọi cần tách.
     * @return Bảng mới.
     */
    fun split(cast: List<CharacterVoice>, alias: String): List<CharacterVoice> {
        val owner = cast.firstOrNull { alias in it.aliases } ?: return cast
        return cast.map { if (it == owner) it.copy(aliases = it.aliases - alias) else it } + CharacterVoice(alias)
    }

    /**
     * Bỏ một người khỏi bảng.
     *
     * @param cast Bảng đang lưu.
     * @param name Tên người cần bỏ.
     * @return Bảng mới.
     */
    fun remove(cast: List<CharacterVoice>, name: String): List<CharacterVoice> = cast.filterNot { it.isNamed(name) }

    /**
     * Bảo đảm người có tên này nằm trong bảng.
     *
     * @param cast Bảng đang lưu.
     * @param name Tên cần có.
     * @return Bảng cũ nếu đã có, ngược lại thêm một người chưa gán giọng.
     */
    private fun withPerson(cast: List<CharacterVoice>, name: String): List<CharacterVoice> =
        if (cast.any { it.isNamed(name) }) cast else cast + CharacterVoice(name)

    /**
     * Cho biết tên này có phải tên chính hay cách gọi khác của người đó.
     *
     * @param name Tên cần so.
     * @return `true` khi trùng.
     */
    private fun CharacterVoice.isNamed(name: String): Boolean {
        val key = CharacterVoice.nameKey(name)
        return allNames.any { CharacterVoice.nameKey(it) == key }
    }
}
