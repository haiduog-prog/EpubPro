package com.epubpro.feature.browser

import android.net.Uri
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R

/**
 * Ô địa chỉ của trình duyệt. Khi không sửa thì chỉ hiện tên trang để vừa chỗ hẹp cạnh các nút; khi sửa thì hiện
 * đủ địa chỉ.
 *
 * @param text Địa chỉ đang sửa.
 * @param currentUrl URL trang đang mở.
 * @param isEditing true khi ô đang được chọn để sửa.
 * @param onEditingChange Gọi khi ô được chọn hoặc bỏ chọn.
 * @param onTextChange Gọi khi nội dung thay đổi.
 * @param onGo Mở địa chỉ vừa nhập.
 * @param modifier Modifier vị trí và bề ngang.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BrowserAddressField(
    text: String,
    currentUrl: String,
    isEditing: Boolean,
    onEditingChange: (Boolean) -> Unit,
    onTextChange: (String) -> Unit,
    onGo: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val site = remember(currentUrl) { siteNameOf(currentUrl) }
    val shownText = if (isEditing || site == null) text else site
    val typography = MaterialTheme.typography
    BasicTextField(
        value = shownText,
        onValueChange = onTextChange,
        modifier = modifier
            .height(48.dp)
            .onFocusChanged { onEditingChange(it.isFocused) },
        textStyle = (if (isEditing) typography.bodyMedium else typography.bodySmall)
            .copy(color = MaterialTheme.colorScheme.onSurface),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { onGo() }),
        singleLine = true,
        interactionSource = interactionSource,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        decorationBox = { innerTextField ->
            OutlinedTextFieldDefaults.DecorationBox(
                value = shownText,
                innerTextField = innerTextField,
                enabled = true,
                singleLine = true,
                visualTransformation = VisualTransformation.None,
                interactionSource = interactionSource,
                placeholder = {
                    Text(
                        text = stringResource(R.string.browser_address_hint),
                        style = typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                trailingIcon = if (isEditing && text.isNotEmpty()) {
                    {
                        IconButton(onClick = { onTextChange("") }) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.browser_address_clear))
                        }
                    }
                } else {
                    null
                },
                contentPadding = PaddingValues(horizontal = if (isEditing) 12.dp else 8.dp)
            )
        }
    )
}

/**
 * Tên trang để hiện khi không sửa địa chỉ. Lấy đúng host thật của trang, không quy về tên miền khác.
 *
 * @param url URL đang mở.
 * @return Host bỏ `www.`, hoặc null khi chưa mở trang nào.
 */
private fun siteNameOf(url: String): String? = Uri.parse(url).host?.removePrefix("www.")?.takeIf { it.isNotEmpty() }
