package com.epubpro.core.storage

import android.content.Context
import com.epubpro.core.designsystem.R
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.mockito.kotlin.any
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.w3c.dom.Element

/** Đường dẫn `strings.xml` dùng chung, tính từ gốc dự án. */
private const val STRINGS_PATH = "core/designsystem/src/main/res/values/strings.xml"

/** Chuỗi thật trong `strings.xml`, tra theo ID lúc chạy test. */
private val realStrings: Map<Int, String> by lazy {
    val file = generateSequence(File(checkNotNull(System.getProperty("user.dir")))) { it.parentFile }
        .map { File(it, STRINGS_PATH) }
        .first { it.isFile }
    val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
    val byName = (0 until nodes.length)
        .map { nodes.item(it) as Element }
        .associate { it.getAttribute("name") to it.textContent.replace("\\'", "'").replace("\\\"", "\"") }
    R.string::class.java.fields
        .filter { it.name in byName }
        .associate { it.getInt(null) to byName.getValue(it.name) }
}

/**
 * [Context] giả trả về chuỗi thật trong `strings.xml`, để unit test JVM kiểm tra đúng câu người dùng thấy
 * mà không cần Robolectric.
 *
 * @return Mock [Context] chỉ trả lời hai dạng `getString`; các hàm khác trả giá trị mặc định của mock.
 */
internal fun contextWithRealStrings(): Context {
    val context = mock<Context>()
    whenever(context.getString(any())).thenAnswer { realStrings.getValue(it.getArgument(0)) }
    whenever(context.getString(any(), anyVararg())).thenAnswer { call ->
        val args = call.arguments.drop(1).toTypedArray()
        realStrings.getValue(call.getArgument(0)).format(*args)
    }
    return context
}
