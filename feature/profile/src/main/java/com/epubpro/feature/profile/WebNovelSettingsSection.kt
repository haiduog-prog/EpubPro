package com.epubpro.feature.profile

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.components.epubProFilterChipColors
import com.epubpro.core.storage.WebNovelContinueMode
import com.epubpro.core.storage.WebNovelPreferences

/**
 * Nhãn hiển thị của chế độ tải tiếp chương.
 *
 * @receiver Chế độ.
 * @return String resource.
 */
@StringRes
internal fun WebNovelContinueMode.labelRes(): Int = when (this) {
    WebNovelContinueMode.MANUAL -> R.string.web_novel_settings_mode_manual
    WebNovelContinueMode.NEAR_END -> R.string.web_novel_settings_mode_near_end
    WebNovelContinueMode.ALL -> R.string.web_novel_settings_mode_all
}

/**
 * Mô tả của chế độ tải tiếp chương.
 *
 * @receiver Chế độ.
 * @return String resource.
 */
@StringRes
private fun WebNovelContinueMode.descriptionRes(): Int = when (this) {
    WebNovelContinueMode.MANUAL -> R.string.web_novel_settings_mode_manual_desc
    WebNovelContinueMode.NEAR_END -> R.string.web_novel_settings_mode_near_end_desc
    WebNovelContinueMode.ALL -> R.string.web_novel_settings_mode_all_desc
}

/**
 * Nội dung cài đặt truyện web: cách tải tiếp chương khi đọc và số chương mỗi đợt.
 *
 * @param preferences Cài đặt hiện tại.
 * @param onModeChange Callback chọn chế độ.
 * @param onBatchSizeChange Callback chọn số chương mỗi đợt.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WebNovelSettingsContent(
    preferences: WebNovelPreferences,
    onModeChange: (WebNovelContinueMode) -> Unit,
    onBatchSizeChange: (Int) -> Unit
) {
    Text(
        text = stringResource(R.string.web_novel_settings_mode_label),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Column(modifier = Modifier.selectableGroup()) {
        WebNovelContinueMode.entries.forEach { mode ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .selectable(
                        selected = mode == preferences.mode,
                        onClick = { onModeChange(mode) },
                        role = Role.RadioButton
                    )
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = mode == preferences.mode, onClick = null)
                Column(modifier = Modifier.padding(start = 12.dp)) {
                    Text(text = stringResource(mode.labelRes()), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = stringResource(mode.descriptionRes()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
    Text(
        text = stringResource(R.string.web_novel_settings_batch_label),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WebNovelPreferences.BATCH_SIZES.forEach { size ->
            FilterChip(
                selected = size == preferences.batchSize,
                onClick = { onBatchSizeChange(size) },
                label = { Text(size.toString()) },
                colors = epubProFilterChipColors()
            )
        }
    }
    Text(
        text = stringResource(R.string.web_novel_settings_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
