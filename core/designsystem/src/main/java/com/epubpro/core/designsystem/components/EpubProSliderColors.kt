package com.epubpro.core.designsystem.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable

/**
 * Bộ màu dùng chung cho `Slider`: phần rãnh chưa kéo tới là `primary` làm mờ.
 * Màu rãnh mặc định của Material (`secondaryContainer`) gần trùng nền thẻ và nền bảng trượt
 * nên không thấy thanh kéo dài tới đâu.
 *
 * @return Màu thanh trượt theo theme hiện tại.
 */
@Composable
fun epubProSliderColors(): SliderColors = SliderDefaults.colors(
    thumbColor = MaterialTheme.colorScheme.primary,
    activeTrackColor = MaterialTheme.colorScheme.primary,
    inactiveTrackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
)
