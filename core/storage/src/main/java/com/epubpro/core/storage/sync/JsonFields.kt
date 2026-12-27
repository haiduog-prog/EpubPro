package com.epubpro.core.storage.sync

import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive

/**
 * Lấy một giá trị đơn, bỏ qua trường thiếu hoặc sai kiểu vì dữ liệu có thể do bản app khác ghi.
 *
 * @param key Tên trường.
 * @return Giá trị, `null` khi không có.
 */
private fun JsonObject.primitive(key: String): JsonPrimitive? = get(key) as? JsonPrimitive

/**
 * Đọc một chuỗi.
 *
 * @param key Tên trường.
 * @return Chuỗi, `null` khi không có.
 */
internal fun JsonObject.text(key: String): String? = primitive(key)?.takeIf { it.isString }?.asString

/**
 * Đọc một số nguyên.
 *
 * @param key Tên trường.
 * @return Giá trị, `0` khi không có.
 */
internal fun JsonObject.int(key: String): Int = long(key).coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()

/**
 * Đọc một số nguyên dài.
 *
 * @param key Tên trường.
 * @return Giá trị, `0` khi không có.
 */
internal fun JsonObject.long(key: String): Long = primitive(key)?.takeIf { it.isNumber }?.asDouble?.toLong() ?: 0L

/**
 * Đọc một số thực.
 *
 * @param key Tên trường.
 * @return Giá trị, `0f` khi không có.
 */
internal fun JsonObject.float(key: String): Float = primitive(key)?.takeIf { it.isNumber }?.asFloat ?: 0f

/**
 * Đọc một công tắc.
 *
 * @param key Tên trường.
 * @return Giá trị, `false` khi không có.
 */
internal fun JsonObject.flag(key: String): Boolean = primitive(key)?.takeIf { it.isBoolean }?.asBoolean ?: false
