package com.epubpro.feature.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Độ mờ chuẩn Material 3 cho nội dung bị vô hiệu hóa. */
private const val DISABLED_CONTENT_ALPHA = 0.38f

/**
 * Một nhóm cài đặt phẳng: tiêu đề màu chủ đạo, bên dưới là các hàng nằm trực tiếp trên nền màn hình.
 *
 * @param title Tiêu đề nhóm, viết hoa chữ đầu.
 * @param modifier Modifier của cả nhóm; không nên thêm lề ngang vì từng hàng đã tự có lề.
 * @param content Các hàng cài đặt trong nhóm.
 */
@Composable
internal fun ProfileSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 4.dp)
                .semantics { heading() }
        )
        content()
    }
}

/**
 * Hàng cài đặt bấm được để mở màn hình, bảng chọn hoặc hộp thoại.
 *
 * @param title Tiêu đề hàng.
 * @param subtitle Giá trị hiện tại hoặc mô tả ngắn; `null` nếu không cần dòng phụ.
 * @param icon Icon đầu hàng.
 * @param onClick Callback khi bấm vào hàng.
 * @param isDestructive `true` cho hành động nguy hiểm (tô màu lỗi).
 * @param showChevron `true` nếu hiện mũi tên cuối hàng.
 */
@Composable
internal fun ProfileNavRow(
    title: String,
    subtitle: String?,
    icon: ImageVector,
    onClick: () -> Unit,
    isDestructive: Boolean = false,
    showChevron: Boolean = true
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ProfileRowLead(
            title = title,
            subtitle = subtitle,
            icon = icon,
            iconTint = if (isDestructive) colors.error else colors.onSurfaceVariant,
            titleColor = if (isDestructive) colors.error else colors.onSurface
        )
        if (showChevron) {
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

/**
 * Hàng cài đặt bật/tắt; cả hàng là một công tắc để TalkBack đọc thành một phần tử.
 *
 * @param title Tiêu đề hàng.
 * @param subtitle Mô tả ngắn; `null` nếu không cần dòng phụ.
 * @param icon Icon đầu hàng.
 * @param checked Trạng thái hiện tại.
 * @param onCheckedChange Callback khi người dùng đổi trạng thái.
 * @param enabled `false` nếu hàng tạm thời không thao tác được.
 */
@Composable
internal fun ProfileToggleRow(
    title: String,
    subtitle: String?,
    icon: ImageVector,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    val colors = MaterialTheme.colorScheme
    val disabledColor = colors.onSurface.copy(alpha = DISABLED_CONTENT_ALPHA)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ProfileRowLead(
            title = title,
            subtitle = subtitle,
            icon = icon,
            iconTint = if (enabled) colors.onSurfaceVariant else disabledColor,
            titleColor = if (enabled) colors.onSurface else disabledColor
        )
        Spacer(modifier = Modifier.width(16.dp))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/**
 * Phần đầu chung của một hàng cài đặt: icon và cột tiêu đề, dòng phụ.
 *
 * @param title Tiêu đề hàng.
 * @param subtitle Dòng phụ, `null` nếu không có.
 * @param icon Icon đầu hàng.
 * @param iconTint Màu icon.
 * @param titleColor Màu tiêu đề.
 */
@Composable
private fun RowScope.ProfileRowLead(
    title: String,
    subtitle: String?,
    icon: ImageVector,
    iconTint: Color,
    titleColor: Color
) {
    Box(modifier = Modifier.width(24.dp), contentAlignment = Alignment.Center) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(24.dp)
        )
    }
    Spacer(modifier = Modifier.width(16.dp))
    Column(modifier = Modifier.weight(1f)) {
        Text(text = title, style = MaterialTheme.typography.bodyLarge, color = titleColor)
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
