package com.epubpro.feature.profile

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.components.epubProFilterChipColors
import com.epubpro.core.designsystem.theme.accentHueChroma
import com.epubpro.core.designsystem.theme.accentSeedArgb
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Một màu gợi ý của bộ chọn màu.
 *
 * @param color Màu gốc vẽ trên ô tròn.
 * @param nameRes Tên màu cho trình đọc màn hình.
 */
private class SuggestedAccent(val color: Color, @StringRes val nameRes: Int)

/** Danh sách màu gợi ý; đây là dữ liệu màu để chọn, không phải token giao diện. */
private val SuggestedAccents = listOf(
    SuggestedAccent(Color(0xFFC62828), R.string.accent_color_red),
    SuggestedAccent(Color(0xFFD9573B), R.string.accent_color_coral),
    SuggestedAccent(Color(0xFFB26A00), R.string.accent_color_amber),
    SuggestedAccent(Color(0xFF7A7A1E), R.string.accent_color_olive),
    SuggestedAccent(Color(0xFF2E7D32), R.string.accent_color_green),
    SuggestedAccent(Color(0xFF00796B), R.string.accent_color_teal),
    SuggestedAccent(Color(0xFF00838F), R.string.accent_color_cyan),
    SuggestedAccent(Color(0xFF1565C0), R.string.accent_color_blue),
    SuggestedAccent(Color(0xFF3949AB), R.string.accent_color_indigo),
    SuggestedAccent(Color(0xFF6A3FA0), R.string.accent_color_purple),
    SuggestedAccent(Color(0xFFAD1457), R.string.accent_color_pink),
    SuggestedAccent(Color(0xFF6D4C41), R.string.accent_color_brown)
)

private const val SWATCH_COLUMNS = 6
private const val MAX_HUE = 360f
private const val MAX_CHROMA = 80f
private const val HUE_STEP = 3f
private const val CHROMA_STEP = 2f

/** Độ đậm của dải cầu vồng trên rãnh "Sắc màu". */
private const val HUE_TRACK_CHROMA = 48f

/** Từ chiều cao màn hình này (dp), bảng không cuộn: khung xem trước tự co để phần điều khiển luôn hiện. */
private const val PINNED_CONTROLS_MIN_HEIGHT_DP = 700

/** Sai số khi so màu nháp với màu gợi ý để đánh dấu đang chọn. */
private const val MATCH_TOLERANCE = 1.5f

/** Chiều cao đầy đủ của khung xem trước. */
private val PreviewHeight = 296.dp

/** Bề rộng cột nhãn của hai thanh trượt, giữ cho hai rãnh thẳng hàng. */
private val SliderLabelWidth = 72.dp

/**
 * Nội dung bảng tự chọn màu chủ đạo, kèm khung xem trước từng màn hình thu nhỏ chọn bằng tab.
 * Không giữ màu nháp và không ghi cài đặt: màu nháp do nơi gọi giữ, chỉ trả ra khi bấm Áp dụng.
 * Màn hình đủ cao thì khung xem trước tự co khi thiếu chỗ, màn hình thấp (xoay ngang) thì cả bảng cuộn.
 *
 * @param hue Sắc độ HCT của màu nháp.
 * @param chroma Độ đậm HCT của màu nháp.
 * @param onDraftChange Callback khi màu nháp đổi, nhận (sắc độ, độ đậm).
 * @param onCancel Callback quay lại bảng trước mà không lưu.
 * @param onApply Callback nhận màu gốc ARGB người dùng chốt.
 */
@Composable
internal fun AccentColorPicker(
    hue: Float,
    chroma: Float,
    onDraftChange: (Float, Float) -> Unit,
    onCancel: () -> Unit,
    onApply: (Int) -> Unit
) {
    val seedArgb = remember(hue, chroma) { accentSeedArgb(hue, chroma) }
    // Mặc định xem trước đúng chế độ sáng/tối đang dùng.
    val isAppDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    var previewDark by rememberSaveable { mutableStateOf(isAppDark) }
    var previewScreen by rememberSaveable { mutableStateOf(AccentPreviewScreen.LIBRARY) }
    val pinControls = LocalConfiguration.current.screenHeightDp >= PINNED_CONTROLS_MIN_HEIGHT_DP

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (pinControls) Modifier else Modifier.verticalScroll(rememberScrollState()))
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AccentPickerHeader(previewDark = previewDark, onPreviewDarkChange = { previewDark = it })

        AccentPreviewTabs(selected = previewScreen, onSelect = { previewScreen = it })

        AccentComponentPreview(
            seedArgb = seedArgb,
            darkTheme = previewDark,
            screen = previewScreen,
            modifier = if (pinControls) {
                Modifier.weight(1f, fill = false).height(PreviewHeight)
            } else {
                Modifier.height(PreviewHeight)
            }
        )

        AccentPickerControls(
            hue = hue,
            chroma = chroma,
            onDraftChange = onDraftChange,
            onCancel = onCancel,
            onApply = { onApply(seedArgb) }
        )
    }
}

/**
 * Tiêu đề bảng chọn màu, kèm hai ô đổi chế độ sáng/tối của khung xem trước.
 *
 * @param previewDark `true` nếu đang xem trước chế độ tối.
 * @param onPreviewDarkChange Callback khi đổi chế độ xem trước.
 */
@Composable
private fun AccentPickerHeader(previewDark: Boolean, onPreviewDarkChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.accent_picker_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Row(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = !previewDark,
                onClick = { onPreviewDarkChange(false) },
                label = { Text(stringResource(R.string.appearance_mode_light)) },
                colors = epubProFilterChipColors()
            )
            FilterChip(
                selected = previewDark,
                onClick = { onPreviewDarkChange(true) },
                label = { Text(stringResource(R.string.appearance_mode_dark)) },
                colors = epubProFilterChipColors()
            )
        }
    }
}

/**
 * Hàng tab chọn màn hình thu nhỏ cần xem trước, tô theo màu của ứng dụng đang dùng.
 *
 * @param selected Màn đang xem.
 * @param onSelect Callback khi chọn màn khác.
 */
@Composable
private fun AccentPreviewTabs(selected: AccentPreviewScreen, onSelect: (AccentPreviewScreen) -> Unit) {
    TabRow(
        selectedTabIndex = selected.ordinal,
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.primary
    ) {
        AccentPreviewScreen.entries.forEach { screen ->
            Tab(
                selected = screen == selected,
                onClick = { onSelect(screen) },
                text = { Text(stringResource(screen.titleRes), softWrap = false, overflow = TextOverflow.Visible) },
                modifier = Modifier.height(48.dp),
                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Phần điều khiển của bảng chọn màu: màu gợi ý, hai thanh trượt và hàng nút.
 *
 * @param hue Sắc độ HCT của màu nháp.
 * @param chroma Độ đậm HCT của màu nháp.
 * @param onDraftChange Callback khi màu nháp đổi, nhận (sắc độ, độ đậm).
 * @param onCancel Callback khi bấm Hủy.
 * @param onApply Callback khi bấm Áp dụng.
 */
@Composable
private fun AccentPickerControls(
    hue: Float,
    chroma: Float,
    onDraftChange: (Float, Float) -> Unit,
    onCancel: () -> Unit,
    onApply: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SuggestedAccentGrid(hue = hue, chroma = chroma, onSelect = onDraftChange)

        val hueColors = remember {
            (0..MAX_HUE.toInt() step 30).map { Color(accentSeedArgb(it.toFloat(), HUE_TRACK_CHROMA)) }
        }
        // Không thêm khoảng cách: mỗi thanh trượt đã cao 48dp.
        Column {
            GradientSlider(
                label = stringResource(R.string.accent_picker_hue),
                value = hue,
                maxValue = MAX_HUE,
                trackColors = hueColors,
                valueDescription = nearestHueName(hue),
                onValueChange = { onDraftChange((it / HUE_STEP).roundToInt() * HUE_STEP, chroma) }
            )
            // Mỗi sắc có độ đậm tối đa khác nhau; thanh trượt dừng ở mức màn hình thật sự hiển thị được.
            val deepestArgb = remember(hue) { accentSeedArgb(hue, MAX_CHROMA) }
            val maxChroma = remember(deepestArgb) { accentHueChroma(deepestArgb).second.coerceAtMost(MAX_CHROMA) }
            val chromaColors = remember(hue) { listOf(Color(accentSeedArgb(hue, 0f)), Color(deepestArgb)) }
            GradientSlider(
                label = stringResource(R.string.accent_picker_chroma),
                value = chroma.coerceAtMost(maxChroma),
                maxValue = maxChroma,
                trackColors = chromaColors,
                onValueChange = { onDraftChange(hue, ((it / CHROMA_STEP).roundToInt() * CHROMA_STEP).coerceAtMost(maxChroma)) }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.action_cancel))
            }
            Button(onClick = onApply, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.reading_defaults_apply))
            }
        }
    }
}

/**
 * Tên màu gợi ý có sắc gần nhất, để trình đọc màn hình nói được màu thay vì chỉ phần trăm.
 *
 * @param hue Sắc độ HCT từ 0 đến 360.
 * @return Tên màu lấy từ `strings.xml`.
 */
@Composable
private fun nearestHueName(hue: Float): String {
    // Bỏ màu nâu vì cùng sắc với cam đỏ, chỉ khác độ đậm.
    val hues = remember {
        SuggestedAccents
            .filter { it.nameRes != R.string.accent_color_brown }
            .map { it.nameRes to accentHueChroma(it.color.toArgb()).first }
    }
    val nearest = hues.minBy { (_, swatchHue) ->
        val distance = abs(hue - swatchHue)
        minOf(distance, MAX_HUE - distance)
    }
    return stringResource(nearest.first)
}

/**
 * Lưới màu gợi ý 6 cột; ô trùng với màu nháp được viền và đánh dấu.
 *
 * @param hue Sắc độ của màu nháp.
 * @param chroma Độ đậm của màu nháp.
 * @param onSelect Callback nhận (sắc độ, độ đậm) của ô được chạm.
 */
@Composable
private fun SuggestedAccentGrid(hue: Float, chroma: Float, onSelect: (Float, Float) -> Unit) {
    val rows = remember {
        SuggestedAccents
            .map { it to accentHueChroma(it.color.toArgb()) }
            .chunked(SWATCH_COLUMNS)
    }
    val groupName = stringResource(R.string.accent_picker_suggested)
    Column(
        modifier = Modifier
            .selectableGroup()
            .semantics { contentDescription = groupName },
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        rows.forEach { row ->
            Row(modifier = Modifier.fillMaxWidth()) {
                row.forEach { (accent, hueChroma) ->
                    val (swatchHue, swatchChroma) = hueChroma
                    val isSelected = abs(hue - swatchHue) <= MATCH_TOLERANCE &&
                        abs(chroma - swatchChroma) <= MATCH_TOLERANCE
                    SuggestedAccentSwatch(
                        accent = accent,
                        isSelected = isSelected,
                        onClick = { onSelect(swatchHue, swatchChroma) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

/**
 * Một ô màu tròn trong vùng chạm cao tối thiểu 48dp.
 *
 * @param accent Màu gợi ý.
 * @param isSelected `true` nếu trùng với màu nháp.
 * @param onClick Callback khi chạm.
 * @param modifier Modifier tùy biến bố cục.
 */
@Composable
private fun SuggestedAccentSwatch(
    accent: SuggestedAccent,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val name = stringResource(accent.nameRes)
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .selectable(selected = isSelected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .then(
                    if (isSelected) {
                        Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                    } else {
                        Modifier
                    }
                )
                .padding(4.dp)
                .clip(CircleShape)
                .background(accent.color),
            contentAlignment = Alignment.Center
        ) {
            if (isSelected) {
                // Dấu chọn nằm trên nền surface để đọc được trên mọi màu gợi ý.
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .padding(2.dp)
                            .size(16.dp)
                    )
                }
            }
        }
    }
}

/**
 * Thanh trượt có rãnh là dải màu; rãnh gốc của [Slider] để trong suốt, dải màu vẽ phía sau.
 *
 * @param label Nhãn hiển thị, đồng thời là mô tả cho trình đọc màn hình.
 * @param value Giá trị hiện tại.
 * @param maxValue Giá trị lớn nhất, thang bắt đầu từ 0.
 * @param trackColors Các màu của dải, từ trái sang phải.
 * @param valueDescription Mô tả giá trị cho trình đọc màn hình; `null` thì đọc phần trăm.
 * @param onValueChange Callback khi kéo.
 */
@Composable
private fun GradientSlider(
    label: String,
    value: Float,
    maxValue: Float,
    trackColors: List<Color>,
    valueDescription: String? = null,
    onValueChange: (Float) -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            modifier = Modifier.width(SliderLabelWidth),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    // Bằng nửa bề rộng núm để hai đầu dải khớp với hai đầu hành trình của núm.
                    .padding(horizontal = 10.dp)
                    .height(12.dp)
                    .clip(CircleShape)
                    .background(Brush.horizontalGradient(trackColors))
            )
            Slider(
                value = value,
                onValueChange = onValueChange,
                valueRange = 0f..maxValue,
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = Color.Transparent,
                    inactiveTrackColor = Color.Transparent
                ),
                modifier = Modifier.semantics {
                    contentDescription = label
                    valueDescription?.let { stateDescription = it }
                }
            )
        }
    }
}
