package com.epubpro.feature.profile

import androidx.annotation.StringRes
import com.epubpro.core.designsystem.R
import com.epubpro.domain.model.FontPreset
import com.epubpro.domain.model.ReadingMode
import com.epubpro.domain.model.TapZoneAction
import com.epubpro.domain.model.TapZoneLayout

/**
 * Tên phông chữ mẫu hiển thị ở màn "Mặc định đọc".
 *
 * @return ID chuỗi tên phông chữ.
 */
@StringRes
internal fun FontPreset.labelRes(): Int = when (this) {
    FontPreset.SERIF -> R.string.reading_defaults_font_serif
    FontPreset.SANS_SERIF -> R.string.reading_defaults_font_sans
    FontPreset.MONOSPACE -> R.string.reading_defaults_font_mono
}

/**
 * Tên chế độ đọc hiển thị dưới tiêu đề mục "Chế độ đọc".
 *
 * @return ID chuỗi tên chế độ.
 */
@StringRes
internal fun ReadingMode.labelRes(): Int = when (this) {
    ReadingMode.SCROLL -> R.string.reading_defaults_mode_scroll
    ReadingMode.SCROLL_HORIZONTAL -> R.string.reading_defaults_mode_scroll_horizontal
    ReadingMode.FLIP -> R.string.reading_defaults_mode_flip
    ReadingMode.CONTINUOUS -> R.string.reading_defaults_mode_continuous
}

/**
 * Tên kiểu chia vùng chạm để lật trang.
 *
 * @return ID chuỗi tên kiểu chia.
 */
@StringRes
internal fun TapZoneLayout.labelRes(): Int = when (this) {
    TapZoneLayout.HORIZONTAL -> R.string.tap_zone_layout_horizontal
    TapZoneLayout.VERTICAL -> R.string.tap_zone_layout_vertical
    TapZoneLayout.BOTTOM_SPLIT -> R.string.tap_zone_layout_bottom_split
}

/**
 * Tên hành động gán cho một vùng chạm.
 *
 * @return ID chuỗi tên hành động.
 */
@StringRes
internal fun TapZoneAction.labelRes(): Int = when (this) {
    TapZoneAction.PREV_PAGE -> R.string.tap_zone_action_prev
    TapZoneAction.NEXT_PAGE -> R.string.tap_zone_action_next
    TapZoneAction.TOGGLE_CONTROLS -> R.string.tap_zone_action_menu
}
