package com.epubpro.core.storage.sync

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Máy này đối với máy chủ và với các máy khác của người dùng. */
@Singleton
class SyncDevice @Inject constructor(@ApplicationContext private val context: Context) {
    /**
     * Mã 32 ký tự hex. Lấy từ mã Android cấp riêng cho app trên từng máy rồi băm, nên không đi theo khi chuyển dữ liệu
     * sang máy mới và không lộ mã gốc. Bản debug và bản phát hành trên cùng máy là hai máy khác nhau.
     */
    @get:SuppressLint("HardwareIds")
    val id: String by lazy {
        SyncBooks.sha256(
            "epubpro-sync:${context.packageName}:" +
                Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        )
    }

    /** Tên người dùng đặt trong Cài đặt, ví dụ "Galaxy S25 Ultra" thay vì mã "SM-S938B"; không có thì là mã máy. */
    val name: String by lazy {
        (Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() }
            ?: Build.MODEL.orEmpty()).take(MAX_NAME)
    }

    private companion object {
        const val MAX_NAME = 80
    }
}
