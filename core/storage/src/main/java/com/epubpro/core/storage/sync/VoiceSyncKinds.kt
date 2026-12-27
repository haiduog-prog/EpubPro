package com.epubpro.core.storage.sync

import com.epubpro.core.storage.BookVoiceCastStore
import com.epubpro.core.storage.BookVoiceProfileStore
import com.epubpro.domain.model.CharacterVoice
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Đọc dữ liệu gắn với sách: sách trên kệ quyết định, phiên nghe online chỉ được dùng khi truyện chưa tải về.
 *
 * @param shelf Kệ sách.
 * @param byBookId Dữ liệu theo ID sách trên máy.
 * @return Dữ liệu theo khóa chung.
 */
private fun <T : Any> byBookKey(shelf: SyncShelf, byBookId: Map<String, T>): Map<String, T> {
    val keys = byBookId.keys.mapNotNull(shelf::keyOf).toSet()
    return keys.mapNotNull { key ->
        val onShelf = shelf.booksByKey[key].orEmpty().map { it.id }
        onShelf.ifEmpty { shelf.bookIdsOf(key) }.firstNotNullOfOrNull(byBookId::get)?.let { key to it }
    }.toMap()
}

/** Giọng đọc riêng của từng sách. */
@Singleton
class VoiceProfileSyncKind @Inject constructor(
    private val books: SyncBooks,
    private val profiles: BookVoiceProfileStore
) : SyncKind {
    override val name: String = "voice"
    override val sendsDeletions: Boolean = true

    override suspend fun read(): LocalItems {
        val shelf = books.shelf()
        val values = byBookKey(shelf, profiles.profiles.value).mapValues { (_, profile) ->
            JsonParser.parseString(BookVoiceProfileStore.encode(profile).toString()).asJsonObject
        }
        return LocalItems(values) { shelf.bookIdsOf(it).isNotEmpty() }
    }

    override suspend fun apply(itemId: String, value: JsonObject?, deviceName: String): Boolean {
        val profile = value?.let { BookVoiceProfileStore.decode(JSONObject(it.toString())) }
        books.shelf().bookIdsOf(itemId).forEach { bookId ->
            if (profile != null) profiles.put(bookId, profile) else profiles.remove(bookId)
        }
        return true
    }

    override suspend fun merge(
        itemId: String,
        base: JsonObject?,
        local: JsonObject?,
        remote: JsonObject?,
        deviceName: String
    ): MergeResult = mergeByField(base, local, remote)
}

/** Nhân vật và giọng đã gán của từng sách, mỗi nhân vật là một trường để hai máy sửa hai người không đè nhau. */
@Singleton
class VoiceCastSyncKind @Inject constructor(
    private val books: SyncBooks,
    private val casts: BookVoiceCastStore
) : SyncKind {
    override val name: String = "cast"
    override val sendsDeletions: Boolean = true

    override suspend fun read(): LocalItems {
        val shelf = books.shelf()
        val all = casts.readAll()
        val saved = all.mapNotNull { (bookId, cast) -> cast?.takeIf { it.isNotEmpty() }?.let { bookId to it } }.toMap()
        // File hỏng thì chưa đụng tới, kẻo bị hiểu là người dùng đã xóa hết nhân vật.
        val unreadable = all.filterValues { it == null }.keys.mapNotNull(shelf::keyOf).toSet()
        return LocalItems(byBookKey(shelf, saved).mapValues { encode(it.value) }) {
            it !in unreadable && shelf.bookIdsOf(it).isNotEmpty()
        }
    }

    override suspend fun apply(itemId: String, value: JsonObject?, deviceName: String): Boolean {
        val cast = value?.let(::decode).orEmpty()
        books.shelf().bookIdsOf(itemId).forEach { bookId ->
            if (cast.isEmpty()) casts.clear(bookId) else casts.write(bookId, cast)
        }
        return true
    }

    override suspend fun merge(
        itemId: String,
        base: JsonObject?,
        local: JsonObject?,
        remote: JsonObject?,
        deviceName: String
    ): MergeResult = mergeByField(base, local, remote)

    internal companion object {
        /**
         * Đổi bảng nhân vật sang dạng gửi đi, khóa là tên đã chuẩn hóa.
         *
         * @param cast Bảng nhân vật.
         * @return Nội dung gửi đi; thứ tự được giữ bằng trường `order`.
         */
        fun encode(cast: List<CharacterVoice>): JsonObject = JsonObject().apply {
            cast.forEachIndexed { index, person ->
                add(CharacterVoice.nameKey(person.name), JsonObject().apply {
                    addProperty("name", person.name)
                    add("aliases", JsonArray().apply { person.aliases.forEach(::add) })
                    person.voiceId?.let { addProperty("voice", it) }
                    addProperty("order", index)
                })
            }
        }

        /**
         * Đọc lại bảng nhân vật.
         *
         * @param value Nội dung nhận được.
         * @return Các nhân vật theo thứ tự đã lưu; mục hỏng bị bỏ qua.
         */
        fun decode(value: JsonObject): List<CharacterVoice> = value.entrySet()
            .mapNotNull { it.value as? JsonObject }
            .sortedBy { it.int("order") }
            .mapNotNull { person ->
                val name = person.text("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                CharacterVoice(
                    name = name,
                    aliases = (person.get("aliases") as? JsonArray)
                        ?.mapNotNull { alias -> alias.takeIf { it.isJsonPrimitive }?.asString }.orEmpty(),
                    voiceId = person.text("voice")
                )
            }
    }
}

/**
 * Gộp hai bản cùng đổi theo từng trường. Một bên xóa hẳn còn bên kia sửa thì giữ bản đã sửa.
 *
 * @param base Bản ở lần đồng bộ trước.
 * @param local Bản trên máy này.
 * @param remote Bản của máy khác.
 * @return Bản đã gộp.
 */
internal fun mergeByField(base: JsonObject?, local: JsonObject?, remote: JsonObject?): MergeResult = when {
    remote == null -> MergeResult.KeepLocal
    local == null -> MergeResult.TakeRemote
    else -> MergeResult.Merged(JsonMerge.merge(base, local, remote))
}
