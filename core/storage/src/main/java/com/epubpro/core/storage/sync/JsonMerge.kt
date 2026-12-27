package com.epubpro.core.storage.sync

import com.google.gson.JsonElement
import com.google.gson.JsonObject

/** Gộp hai bản JSON cùng xuất phát từ một bản cũ, theo từng trường. */
internal object JsonMerge {
    /**
     * Gộp ba chiều: trường chỉ một bên đổi thì lấy bên đó; cả hai cùng đổi một trường thì lấy bản của máy khác, vì bản
     * đó đã nằm trên máy chủ và có thể đã tới các máy còn lại.
     *
     * @param base Bản cũ chung, `null` khi chưa từng có chung.
     * @param local Bản trên máy này.
     * @param remote Bản của máy khác.
     * @return Bản đã gộp.
     */
    fun merge(base: JsonObject?, local: JsonObject, remote: JsonObject): JsonObject {
        val merged = JsonObject()
        (remote.keySet() + local.keySet()).forEach { key ->
            pick(base?.get(key), local.get(key), remote.get(key))?.let { merged.add(key, it) }
        }
        return merged
    }

    /**
     * Chọn giá trị của một trường.
     *
     * @param base Giá trị cũ.
     * @param local Giá trị trên máy này.
     * @param remote Giá trị của máy khác.
     * @return Giá trị được chọn, `null` khi trường bị bỏ.
     */
    private fun pick(base: JsonElement?, local: JsonElement?, remote: JsonElement?): JsonElement? = when {
        local == remote || local == base -> remote
        remote == base -> local
        local is JsonObject && remote is JsonObject -> merge(base as? JsonObject, local, remote)
        else -> remote ?: local
    }
}
