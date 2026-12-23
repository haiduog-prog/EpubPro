package com.epubpro.core.designsystem.components

import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableChipColors
import androidx.compose.runtime.Composable

/**
 * Bộ màu dùng chung cho `FilterChip`: ô đang chọn có nền `primary`.
 * Màu chọn mặc định của Material (`secondaryContainer`) gần trùng nền thẻ ở các bộ màu trung tính
 * nên không nhận ra được ô nào đang chọn.
 *
 * @return Màu ô chọn theo theme hiện tại.
 */
@Composable
fun epubProFilterChipColors(): SelectableChipColors = FilterChipDefaults.filterChipColors(
    selectedContainerColor = MaterialTheme.colorScheme.primary,
    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
    selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary,
    selectedTrailingIconColor = MaterialTheme.colorScheme.onPrimary
)
