package com.epubpro.feature.reader.recap

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.theme.EpubProTheme

/**
 * Thẻ nhỏ ở đáy trang mời xem lại phần đã đọc khi quay lại sách sau vài ngày.
 *
 * @param days Số ngày đã nghỉ.
 * @param containerColor Màu nền theo giao diện đọc.
 * @param contentColor Màu chữ theo giao diện đọc.
 * @param accentColor Màu nhấn theo giao diện đọc.
 * @param onReview Mở phần nhắc lại.
 * @param onDismiss Đóng thẻ.
 * @param modifier Vị trí của thẻ trên trang.
 */
@Composable
internal fun ComeBackCard(
    days: Int,
    containerColor: Color,
    contentColor: Color,
    accentColor: Color,
    onReview: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(16.dp),
        shadowElevation = 4.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
        ) {
            Text(
                text = stringResource(R.string.reader_comeback_message, days),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onReview,
                colors = ButtonDefaults.textButtonColors(contentColor = accentColor),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(stringResource(R.string.reader_comeback_review))
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close))
            }
        }
    }
}

/**
 * Xem trước thẻ quay lại: sáng, tối và chữ phóng to.
 */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun ComeBackCardPreview() {
    EpubProTheme(darkTheme = isSystemInDarkTheme()) {
        Surface {
            Column(modifier = Modifier.padding(16.dp)) {
                ComeBackCard(
                    days = 5,
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    accentColor = MaterialTheme.colorScheme.primary,
                    onReview = {},
                    onDismiss = {}
                )
            }
        }
    }
}
