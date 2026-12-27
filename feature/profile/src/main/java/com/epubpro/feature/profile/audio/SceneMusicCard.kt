package com.epubpro.feature.profile.audio

import android.content.res.Configuration
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.components.epubProSliderColors
import com.epubpro.core.designsystem.theme.EpubProTheme
import com.epubpro.domain.model.SceneMood
import com.epubpro.domain.model.SceneMusicSettings
import com.epubpro.domain.model.SceneTrack
import kotlin.math.roundToInt

/**
 * Thẻ nhạc nền nối với [SceneMusicViewModel] và bộ chọn file của hệ thống.
 *
 * @param viewModel Cài đặt nhạc nền.
 */
@Composable
internal fun SceneMusicSection(viewModel: SceneMusicViewModel = hiltViewModel()) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pickingMood by rememberSaveable { mutableStateOf<SceneMood?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val mood = pickingMood
        if (uri != null && mood != null) viewModel.setTrack(mood, uri.toString())
        pickingMood = null
    }
    SceneMusicCard(
        settings = settings,
        onEnabledChange = viewModel::setEnabled,
        onVolumeChange = viewModel::setVolume,
        onPick = { mood ->
            pickingMood = mood
            runCatching { picker.launch(arrayOf("audio/*")) }.onFailure {
                Toast.makeText(context, R.string.audio_scene_picker_missing, Toast.LENGTH_SHORT).show()
            }
        },
        onRemove = viewModel::removeTrack
    )
}

/**
 * Thẻ "Nhạc nền theo cảnh": công tắc, âm lượng và nhạc cho từng loại cảnh. Khi tắt chỉ còn công tắc.
 *
 * @param settings Cài đặt hiện tại.
 * @param onEnabledChange Gọi khi bật hoặc tắt.
 * @param onVolumeChange Gọi khi đổi âm lượng.
 * @param onPick Gọi để chọn file cho một loại cảnh.
 * @param onRemove Gọi để bỏ nhạc của một loại cảnh.
 */
@Composable
internal fun SceneMusicCard(
    settings: SceneMusicSettings,
    onEnabledChange: (Boolean) -> Unit,
    onVolumeChange: (Int) -> Unit,
    onPick: (SceneMood) -> Unit,
    onRemove: (SceneMood) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        AudioSwitchRow(
            title = stringResource(R.string.audio_scene_title),
            description = stringResource(R.string.audio_scene_desc),
            checked = settings.isEnabled,
            onCheckedChange = onEnabledChange
        )
        if (!settings.isEnabled) return@Card
        HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp))
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val volumeLabel = stringResource(R.string.audio_scene_volume)
            val volumeValue = stringResource(R.string.audio_scene_volume_value, settings.volumePercent)
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(volumeLabel)
                    Text(volumeValue, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = settings.volumePercent.toFloat(),
                    onValueChange = { onVolumeChange(it.roundToInt()) },
                    valueRange = 0f..100f,
                    colors = epubProSliderColors(),
                    modifier = Modifier.semantics {
                        contentDescription = volumeLabel
                        stateDescription = volumeValue
                    }
                )
            }
            SceneMood.entries.forEach { mood ->
                SceneTrackRow(
                    moodName = stringResource(mood.nameRes()),
                    track = settings.tracks[mood],
                    onPick = { onPick(mood) },
                    onRemove = { onRemove(mood) }
                )
            }
            Text(
                text = stringResource(R.string.audio_scene_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Một dòng loại cảnh: tên cảnh, tên file và nút chọn, bỏ.
 *
 * @param moodName Tên loại cảnh.
 * @param track Bản nhạc đã chọn, `null` nếu chưa.
 * @param onPick Gọi để chọn hoặc đổi file.
 * @param onRemove Gọi để bỏ file.
 */
@Composable
private fun SceneTrackRow(moodName: String, track: SceneTrack?, onPick: () -> Unit, onRemove: () -> Unit) {
    val pickDescription = stringResource(
        if (track == null) R.string.audio_scene_pick_description else R.string.audio_scene_change_description,
        moodName
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(moodName, fontWeight = FontWeight.Medium)
            Text(
                text = when {
                    track == null -> stringResource(R.string.audio_scene_no_track)
                    else -> track.name ?: stringResource(R.string.audio_scene_unnamed_track)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (track?.isUnreadable == true) {
                Text(
                    text = stringResource(R.string.audio_scene_unreadable),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
        OutlinedButton(
            onClick = onPick,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .semantics { contentDescription = pickDescription }
        ) {
            Text(stringResource(if (track == null) R.string.audio_scene_pick else R.string.audio_scene_change))
        }
        if (track != null) {
            IconButton(onClick = onRemove) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.audio_scene_remove_description, moodName)
                )
            }
        }
    }
}

/**
 * Tên hiển thị của loại cảnh.
 *
 * @return Resource chuỗi.
 */
@StringRes
private fun SceneMood.nameRes(): Int = when (this) {
    SceneMood.CALM -> R.string.audio_scene_mood_calm
    SceneMood.TENSE -> R.string.audio_scene_mood_tense
    SceneMood.BATTLE -> R.string.audio_scene_mood_battle
    SceneMood.SAD -> R.string.audio_scene_mood_sad
}

/**
 * Khung xem trước dùng chung cho các trạng thái của thẻ.
 *
 * @param settings Cài đặt cần hiển thị.
 */
@Composable
private fun SceneMusicPreviewContent(settings: SceneMusicSettings) {
    EpubProTheme(darkTheme = isSystemInDarkTheme()) {
        Surface {
            SceneMusicCard(
                settings = settings,
                onEnabledChange = {},
                onVolumeChange = {},
                onPick = {},
                onRemove = {}
            )
        }
    }
}

/** Xem trước khi đang tắt. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun SceneMusicOffPreview() = SceneMusicPreviewContent(SceneMusicSettings())

/** Xem trước khi bật nhưng chưa chọn nhạc. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun SceneMusicEmptyPreview() = SceneMusicPreviewContent(SceneMusicSettings(isEnabled = true))

/** Xem trước khi đã chọn đủ bốn loại. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun SceneMusicChosenPreview() = SceneMusicPreviewContent(
    SceneMusicSettings(
        isEnabled = true,
        tracks = mapOf(
            SceneMood.CALM to SceneTrack("content://a", "mua-roi.mp3"),
            SceneMood.TENSE to SceneTrack("content://b", "buoc-chan-trong-dem-ten-rat-dai-de-thu-cat-chu.mp3"),
            SceneMood.BATTLE to SceneTrack("content://c", "trong-tran.ogg"),
            SceneMood.SAD to SceneTrack("content://d", null)
        )
    )
)

/** Xem trước khi có file không mở được. */
@Preview(name = "Sáng 360dp", widthDp = 360)
@Preview(name = "Tối 360dp", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Chữ 1.3x", widthDp = 360, fontScale = 1.3f)
@Composable
fun SceneMusicUnreadablePreview() = SceneMusicPreviewContent(
    SceneMusicSettings(
        isEnabled = true,
        volumePercent = 35,
        tracks = mapOf(
            SceneMood.CALM to SceneTrack("content://a", "mua-roi.mp3"),
            SceneMood.BATTLE to SceneTrack("content://c", "trong-tran.ogg", isUnreadable = true)
        )
    )
)
